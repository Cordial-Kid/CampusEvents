"""HTTP integration tests using a temporary database and independent client sessions."""

import base64
from concurrent.futures import ThreadPoolExecutor
from contextlib import closing
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import threading
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from server.campus_server import connect, create_account, initialize, make_server, now_ms


class SharedFlowTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.database = Path(directory.name) / 'test.sqlite3'
        initialize(self.database)
        with closing(connect(self.database)) as db, db:
            create_account(db, 'admin_test', '管理员', 'TestPassword01', 'admin')
        server = make_server('127.0.0.1', 0, self.database)
        self.addCleanup(server.server_close)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(thread.join)
        self.addCleanup(server.shutdown)
        self.origin = f'http://127.0.0.1:{server.server_port}'
        self.admin = self.call('POST', '/api/login', data={
            'username': 'admin_test', 'password': 'TestPassword01',
        })['token']

    def call(self, method, path, token=None, data=None, expect=200):
        headers = {'Content-Type': 'application/json'}
        if token:
            headers['Authorization'] = f'Bearer {token}'
        request = Request(self.origin + path, method=method, headers=headers,
                          data=None if data is None else json.dumps(data).encode())
        try:
            response = urlopen(request, timeout=8)
        except HTTPError as error:
            response = error
        with response:
            self.assertEqual(expect, response.code, response.read() if expect != response.code else '')
            payload = response.read()
            return json.loads(payload) if response.headers.get_content_type() == 'application/json' else payload

    def student(self, number):
        return self.call('POST', '/api/register', data={
            'username': f'student_{number}', 'password': 'TestPassword02',
            'name': f'同学{number}', 'role': 'admin',
        })['token']

    def event(self, capacity=3):
        now = now_ms()
        payload = {'title': '科技讲座', 'location': '实验楼', 'description': '共享签到测试', 'category': 'TECH',
                   'start_at': now + 60_000, 'end_at': now + 180_000, 'deadline': now + 60_000,
                   'capacity': capacity}
        event_id = self.call('POST', '/api/events', self.admin, payload)['id']
        return f'/api/events/{event_id}', payload

    def start_event(self, path, payload):
        now = now_ms()
        started = dict(payload, start_at=now - 1000, deadline=now - 1000, version=1)
        self.call('PUT', path, self.admin, started)
        self.call('PUT', path, self.admin, started, expect=409)

    def test_publish_register_photo_and_review_with_distinct_sessions(self):
        student = self.student(1)
        second = self.student(2)
        path, payload = self.event()
        self.call('POST', '/api/events', student, payload, expect=403)
        self.assertTrue(self.call('GET', '/api/events', student)['events'][0]['can_register'])
        self.call('POST', path + '/register', student)
        self.assertEqual(1, self.call('GET', '/api/events', self.admin)['events'][0]['registered_count'])
        self.start_event(path, payload)
        photo = b'\xff\xd8\xff\xe0\x00\x10JFIF\x00\x01\x01\x00\x00\x01\x00\x01\x00\x00\xff\xd9'
        data = {'photo': base64.b64encode(photo).decode()}
        self.call('POST', path + '/photo', second, data, expect=409)
        self.assertEqual('pending', self.call('POST', path + '/photo', student, data)['state'])
        self.assertEqual('pending', self.call('POST', path + '/photo', student, data)['state'])
        proofs = self.call('GET', path + '/proofs', self.admin)['proofs']
        self.assertEqual(1, len(proofs))
        proof = f"/api/proofs/{proofs[0]['id']}"
        self.call('GET', proof + '/image', student, expect=403)
        self.assertEqual(photo, self.call('GET', proof + '/image', self.admin))
        self.call('POST', proof + '/review', self.admin, {'approve': False})
        self.assertEqual('rejected', self.call('GET', '/api/events', student)['events'][0]['photo_state'])
        self.call('POST', path + '/photo', student, data)
        latest = self.call('GET', path + '/proofs', self.admin)['proofs'][0]
        self.call('POST', f"/api/proofs/{latest['id']}/review", self.admin, {'approve': True})
        result = self.call('GET', '/api/events', student)['events'][0]
        self.assertEqual('photo', result['method'])
        self.assertEqual(latest['submitted_at'], result['checked_at'])
        self.call('POST', path + '/feedback', student, {'rating': 5, 'feedback': '活动很有帮助'})
        feedback = self.call('GET', '/api/events', student)['events'][0]
        self.assertEqual((5, '活动很有帮助'), (feedback['rating'], feedback['feedback']))
        self.assertIsNone(self.call('GET', '/api/events', second)['events'][0]['checked_at'])
        self.call('POST', '/api/logout', student)
        self.call('GET', '/api/events', student, expect=401)

    def test_nfc_wrong_event_expiry_and_duplicate(self):
        student = self.student(1)
        first, event = self.event()
        second, other = self.event()
        self.call('POST', first + '/register', student)
        self.call('POST', second + '/register', student)
        self.call('POST', first + '/nfc-pass', self.admin, expect=409)
        self.start_event(first, event)
        self.start_event(second, other)
        self.call('POST', first + '/nfc-pass', student, expect=403)
        credential = self.call('POST', first + '/nfc-pass', self.admin)['pass']
        self.call('POST', second + '/nfc-check', student, {'pass': credential}, expect=409)
        with closing(connect(self.database)) as db, db:
            db.execute('UPDATE nfc_passes SET expires_at=0')
        self.call('POST', first + '/nfc-check', student, {'pass': credential}, expect=409)
        credential = self.call('POST', first + '/nfc-pass', self.admin)['pass']
        for _ in range(2):
            self.assertEqual('checked', self.call('POST', first + '/nfc-check', student, {'pass': credential})['state'])
        outcomes = self.call('GET', '/api/events', student)['events']
        self.assertEqual(['nfc'], [event['method'] for event in outcomes if event['method']])

    def test_concurrent_registrations_respect_capacity(self):
        tokens = [self.student(1), self.student(2)]
        path, _ = self.event(capacity=1)

        def request(token):
            call = Request(self.origin + path + '/register', method='POST', headers={'Authorization': f'Bearer {token}'})
            try:
                with urlopen(call, timeout=5) as response:
                    return response.code
            except HTTPError as error:
                with error:
                    return error.code

        with ThreadPoolExecutor(max_workers=2) as pool:
            self.assertEqual([200, 409], sorted(pool.map(request, tokens)))
        self.assertEqual(1, self.call('GET', '/api/events', self.admin)['events'][0]['registered_count'])

    def test_import_joins_the_existing_event_list_and_is_idempotent(self):
        student = self.student(1)
        _, existing = self.event()
        new = dict(existing, title='本机活动', source_type='OFFICIAL', source_name='学院',
                   source_url='https://www.buaa.edu.cn/')
        payload = {'events': [existing, new]}
        path = '/api/events/import'
        self.call('POST', path, student, payload, expect=403)
        self.assertEqual(1, self.call('POST', path, self.admin, payload)['added'])
        self.assertEqual(0, self.call('POST', path, self.admin, payload)['added'])
        events = self.call('GET', '/api/events', student)['events']
        imported = next(event for event in events if event['title'] == '本机活动')
        self.assertEqual(2, len(events))
        self.assertEqual('https://www.buaa.edu.cn/', imported['source_url'])
        self.call('POST', f"/api/events/{imported['id']}/register", student)
        self.call('POST', f"/api/events/{imported['id']}/unregister", student)
        ended = self.call('GET', '/api/events', student)['events']
        row = next(event for event in ended if event['title'] == '本机活动')
        self.assertFalse(row['registered'])
        self.assertIsNotNone(row['cancelled_at'])


if __name__ == '__main__':
    unittest.main()
