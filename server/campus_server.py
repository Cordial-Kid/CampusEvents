"""CampusEvents shared server. Run with Python 3.10+ and the standard library."""

import argparse
import base64
import binascii
from contextlib import closing
import getpass
import hashlib
import hmac
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import logging
from pathlib import Path
import re
import secrets
import sqlite3
import time
from urllib.parse import urlsplit


PHOTO_LIMIT = 2 * 1024 * 1024
SESSION_MS = 7 * 24 * 60 * 60 * 1000
NFC_MS = 90_000
CATEGORIES = {'TECH', 'SPORT', 'ACADEMIC'}


class ApiError(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status


def now_ms():
    return time.time_ns() // 1_000_000


def connect(path):
    db = sqlite3.connect(path, timeout=8)
    db.row_factory = sqlite3.Row
    db.execute('PRAGMA foreign_keys = ON')
    return db


def initialize(path):
    with closing(connect(path)) as db, db:
        db.executescript(Path(__file__).with_name('schema.sql').read_text(encoding='utf-8'))
        db.execute('BEGIN IMMEDIATE')
        extensions = {
            'events': {'source_type': "TEXT NOT NULL DEFAULT 'MANUAL'", 'source_name': "TEXT NOT NULL DEFAULT ''",
                       'source_url': "TEXT NOT NULL DEFAULT ''", 'created_at': 'INTEGER NOT NULL DEFAULT 0',
                       'updated_at': 'INTEGER NOT NULL DEFAULT 0'},
            'registrations': {'registered_at': 'INTEGER NOT NULL DEFAULT 0', 'cancelled_at': 'INTEGER'},
            'attendance': {'rating': 'INTEGER', 'feedback': "TEXT NOT NULL DEFAULT ''"},
        }
        for table, columns in extensions.items():
            existing = {column['name'] for column in db.execute(f'PRAGMA table_info({table})')}
            for column, definition in columns.items():
                if column not in existing:
                    db.execute(f'ALTER TABLE {table} ADD COLUMN {column} {definition}')


def trimmed(data, key, maximum, optional=False):
    value = data.get(key, '')
    if not isinstance(value, str) or '\x00' in value or len(value.strip()) > maximum:
        raise ApiError(400, f'{key} 格式不正确')
    value = value.strip()
    if not optional and not value:
        raise ApiError(400, f'{key} 不能为空')
    return value


def integer(data, key, lower, upper):
    value = data.get(key)
    if type(value) is not int or not lower <= value <= upper:
        raise ApiError(400, f'{key} 数值无效')
    return value


def hash_password(password, salt):
    return hashlib.pbkdf2_hmac('sha256', password.encode(), salt, 600_000)


def digest(token):
    return hashlib.sha256(token.encode()).digest()


def create_account(db, username, name, password, role='student'):
    if not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]{3,23}', username):
        raise ApiError(400, '账号须以字母开头，包含 4–24 位字母、数字或下划线')
    if not isinstance(password, str) or not 8 <= len(password) <= 64 or not (
        re.search(r'[A-Za-z]', password) and re.search(r'[0-9]', password)
    ):
        raise ApiError(400, '密码须为 8–64 字，包含字母和数字')
    salt = secrets.token_bytes(16)
    try:
        cursor = db.execute(
            'INSERT INTO users(username,name,role,salt,password_hash) VALUES(?,?,?,?,?)',
            (username, name, role, salt, hash_password(password, salt)),
        )
    except sqlite3.IntegrityError as exc:
        raise ApiError(409, '账号已存在') from exc
    return db.execute('SELECT * FROM users WHERE id=?', (cursor.lastrowid,)).fetchone()


def account_view(user):
    return {key: user[key] for key in ('id', 'username', 'name', 'role')}


def start_session(db, user, now):
    token = secrets.token_urlsafe(32)
    db.execute('DELETE FROM sessions WHERE expires_at <= ?', (now,))
    db.execute('INSERT INTO sessions VALUES (?, ?, ?)', (digest(token), user['id'], now + SESSION_MS))
    return {'user': account_view(user), 'token': token}


def load_user(db, token, now):
    if not token:
        return None
    user = db.execute('''SELECT u.* FROM users u JOIN sessions s ON s.user_id = u.id
                         WHERE s.token_hash = ? AND s.expires_at > ?''', (digest(token), now)).fetchone()
    if user is None:
        raise ApiError(401, '登录已失效，请重新登录')
    return user


def require_role(user, role=None):
    if user is None:
        raise ApiError(401, '请先登录共享账号')
    if role and user['role'] != role:
        raise ApiError(403, '当前账号没有此权限')


def get_event(db, event_id):
    event = db.execute('SELECT * FROM events WHERE id=?', (event_id,)).fetchone()
    if event is None:
        raise ApiError(404, '活动不存在')
    return event


def active_count(db, event_id):
    return db.execute('SELECT count(*) FROM registrations WHERE event_id=? AND cancelled_at IS NULL', (event_id,)).fetchone()[0]


def event_views(db, user, now):
    student_id = user['id'] if user and user['role'] == 'student' else 0
    rows = db.execute('''
        SELECT e.*, (SELECT count(*) FROM registrations WHERE event_id=e.id AND cancelled_at IS NULL) AS registered_count,
               r.student_id IS NOT NULL AND r.cancelled_at IS NULL AS registered,
               r.registered_at, r.cancelled_at, a.checked_at, a.method, a.rating, a.feedback,
               (SELECT p.state FROM photo_checks p WHERE p.event_id=e.id AND p.student_id=?
                 ORDER BY p.id DESC LIMIT 1) AS photo_state
        FROM events e
        LEFT JOIN registrations r ON r.event_id=e.id AND r.student_id=?
        LEFT JOIN attendance a ON a.event_id=e.id AND a.student_id=?
        ORDER BY e.start_at,e.id
    ''', (student_id, student_id, student_id))
    events = []
    for row in rows:
        item = dict(row)
        item['registered'] = bool(row['registered'])
        active = not row['cancelled']
        item['can_register'] = bool(student_id and active and not row['registered']
                                    and now < min(row['deadline'], row['start_at'])
                                    and row['registered_count'] < row['capacity'])
        item['can_cancel'] = bool(student_id and active and row['registered'] and now < row['start_at']
                                  and row['checked_at'] is None and not row['photo_state'])
        item['can_check_in'] = bool(student_id and active and row['registered'] and row['checked_at'] is None
                                    and row['start_at'] <= now < row['end_at'])
        item['live'] = active and row['start_at'] <= now < row['end_at']
        events.append(item)
    return events


def event_fields(data):
    title = trimmed(data, 'title', 120)
    location = trimmed(data, 'location', 160)
    description = trimmed(data, 'description', 2000, optional=True)
    category = trimmed(data, 'category', 12)
    if category not in CATEGORIES:
        raise ApiError(400, '请选择有效分类')
    start = integer(data, 'start_at', 1, 4_102_444_800_000)
    end = integer(data, 'end_at', start + 1, 4_102_444_800_000)
    deadline = integer(data, 'deadline', 1, start)
    capacity = integer(data, 'capacity', 1, 10000)
    return title, location, description, category, start, end, deadline, capacity


def source_fields(data, event=None):
    if event is not None and 'source_type' not in data:
        return event['source_type'], event['source_name'], event['source_url']
    source_type = data.get('source_type', 'MANUAL')
    if source_type not in ('OFFICIAL', 'MANUAL'):
        raise ApiError(400, '请选择活动来源')
    source_name = trimmed(data, 'source_name', 160, optional=True)
    source_url = trimmed(data, 'source_url', 600, optional=True)
    if source_url:
        try:
            uri = urlsplit(source_url)
            if uri.scheme not in ('http', 'https') or not uri.hostname or uri.username:
                raise ValueError()
        except ValueError as exc:
            raise ApiError(400, '活动来源链接无效') from exc
    return source_type, source_name, source_url


def insert_event(db, fields, source, now):
    cursor = db.execute('''INSERT INTO events(title,location,description,category,start_at,end_at,deadline,capacity,
                           source_type,source_name,source_url,created_at,updated_at)
                           VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)''', (*fields, *source, now, now))
    return cursor.lastrowid


def import_events(db, data, now):
    entries = data.get('events')
    if not isinstance(entries, list) or len(entries) > 100:
        raise ApiError(400, '每次最多导入 100 场活动')
    added = 0
    for entry in entries:
        if not isinstance(entry, dict):
            raise ApiError(400, '本机活动格式有误')
        values = event_fields(entry)
        source = source_fields(entry)
        identity = (values[0], values[1], values[4], values[5])
        fingerprint = digest(json.dumps(identity, ensure_ascii=False))
        if db.execute('SELECT 1 FROM imported_events WHERE fingerprint=?', (fingerprint,)).fetchone():
            continue
        existing = db.execute('SELECT id FROM events WHERE title=? AND location=? AND start_at=? AND end_at=? ORDER BY id LIMIT 1',
                              identity).fetchone()
        event_id = existing['id'] if existing else insert_event(db, values, source, now)
        db.execute('INSERT INTO imported_events VALUES (?,?)', (fingerprint, event_id))
        added += existing is None
    return {'added': added, 'skipped': len(entries) - added}


def require_open(event, now):
    if event['cancelled'] or not event['start_at'] <= now < event['end_at']:
        raise ApiError(409, '签到仅在活动进行期间开放')


def require_enrollment(db, event_id, student_id):
    row = db.execute('SELECT 1 FROM registrations WHERE event_id=? AND student_id=? AND cancelled_at IS NULL',
                     (event_id, student_id)).fetchone()
    if row is None:
        raise ApiError(409, '请先报名活动')


def decode_photo(data):
    encoded = data.get('photo')
    if not isinstance(encoded, str) or len(encoded) > (PHOTO_LIMIT + 2) // 3 * 4:
        raise ApiError(400, '请提交 2 MB 以内的现场照片')
    try:
        photo = base64.b64decode(encoded, validate=True)
    except (binascii.Error, ValueError) as exc:
        raise ApiError(400, '照片格式无效') from exc
    if not 4 < len(photo) <= PHOTO_LIMIT or not photo.startswith(b'\xff\xd8\xff') or not photo.endswith(b'\xff\xd9'):
        raise ApiError(400, '请提交有效的 JPEG 照片')
    return photo


def post_event_action(db, user, event, action, data, now):
    event_id = event['id']
    if action == 'cancel':
        require_role(user, 'admin')
        if 'version' in data and integer(data, 'version', 1, 2**53 - 1) != event['version']:
            raise ApiError(409, '活动已更新，请刷新后重试')
        db.execute('UPDATE events SET cancelled=1,version=version+1,updated_at=? WHERE id=? AND cancelled=0', (now, event_id))
        db.execute('DELETE FROM nfc_passes WHERE event_id=?', (event_id,))
        return {'ok': True}
    if action == 'nfc-pass':
        require_role(user, 'admin')
        require_open(event, now)
        token = secrets.token_urlsafe(24)
        expires = min(now + NFC_MS, event['end_at'])
        db.execute('''INSERT INTO nfc_passes VALUES (?, ?, ?) ON CONFLICT(event_id)
                      DO UPDATE SET token_hash=excluded.token_hash, expires_at=excluded.expires_at''',
                   (event_id, digest(token), expires))
        return {'pass': token, 'valid_ms': expires - now}

    require_role(user, 'student')
    student_id = user['id']
    pair = (event_id, student_id)
    if event['cancelled']:
        raise ApiError(409, '活动已取消')
    if action == 'register':
        if db.execute('SELECT 1 FROM registrations WHERE event_id=? AND student_id=? AND cancelled_at IS NULL', pair).fetchone():
            return {'ok': True}
        if now >= min(event['deadline'], event['start_at']):
            raise ApiError(409, '报名已截止')
        if active_count(db, event_id) >= event['capacity']:
            raise ApiError(409, '活动名额已满')
        db.execute('''INSERT INTO registrations(event_id,student_id,registered_at,cancelled_at) VALUES (?,?,?,NULL)
                      ON CONFLICT(event_id,student_id) DO UPDATE SET registered_at=excluded.registered_at,cancelled_at=NULL''',
                   (*pair, now))
        return {'ok': True}
    if action == 'unregister':
        if now >= event['start_at'] or db.execute(
            'SELECT 1 FROM photo_checks WHERE event_id=? AND student_id=?', pair
        ).fetchone() or db.execute('SELECT 1 FROM attendance WHERE event_id=? AND student_id=?', pair).fetchone():
            raise ApiError(409, '活动已开始或已有签到记录，无法取消报名')
        db.execute('UPDATE registrations SET cancelled_at=? WHERE event_id=? AND student_id=? AND cancelled_at IS NULL',
                   (now, *pair))
        return {'ok': True}

    require_enrollment(db, event_id, student_id)
    checked = db.execute('SELECT 1 FROM attendance WHERE event_id=? AND student_id=?', pair).fetchone()
    if action == 'feedback':
        if not checked:
            raise ApiError(409, '请先完成活动签到')
        rating = integer(data, 'rating', 1, 5)
        feedback = trimmed(data, 'feedback', 500)
        db.execute('UPDATE attendance SET rating=?,feedback=? WHERE event_id=? AND student_id=?',
                   (rating, feedback, *pair))
        return {'ok': True}
    if checked:
        return {'state': 'checked'}
    require_open(event, now)
    if action == 'photo':
        if db.execute("SELECT 1 FROM photo_checks WHERE event_id=? AND student_id=? AND state='pending'", pair).fetchone():
            return {'state': 'pending'}
        db.execute('''INSERT INTO photo_checks(event_id, student_id, submitted_at, image, state)
                      VALUES (?, ?, ?, ?, 'pending')''', (*pair, now, decode_photo(data)))
        return {'state': 'pending'}
    if action == 'nfc-check':
        token = trimmed(data, 'pass', 64)
        current = db.execute('SELECT * FROM nfc_passes WHERE event_id=?', (event_id,)).fetchone()
        if current is None or current['expires_at'] <= now or not hmac.compare_digest(current['token_hash'], digest(token)):
            raise ApiError(409, 'NFC 签到凭证已失效或属于其他活动')
        db.execute("INSERT INTO attendance(event_id,student_id,checked_at,method) VALUES (?, ?, ?, 'nfc')", (*pair, now))
        db.execute("UPDATE photo_checks SET state='superseded' WHERE event_id=? AND student_id=? AND state='pending'", pair)
        return {'state': 'checked'}
    raise ApiError(404, '接口不存在')


def review_proof(db, user, proof_id, data, now):
    if type(data.get('approve')) is not bool:
        raise ApiError(400, '请选择通过或驳回')
    proof = db.execute('SELECT id, event_id, student_id, submitted_at, state FROM photo_checks WHERE id=?',
                       (proof_id,)).fetchone()
    if proof is None:
        raise ApiError(404, '签到申请不存在')
    state = 'approved' if data['approve'] else 'rejected'
    if proof['state'] == state:
        return {'state': state}
    if proof['state'] != 'pending':
        raise ApiError(409, '这条申请已处理')
    if data['approve']:
        if get_event(db, proof['event_id'])['cancelled']:
            raise ApiError(409, '活动已取消')
        require_enrollment(db, proof['event_id'], proof['student_id'])
        db.execute("INSERT INTO attendance(event_id,student_id,checked_at,method) VALUES (?, ?, ?, 'photo')",
                   (proof['event_id'], proof['student_id'], proof['submitted_at']))
    db.execute('UPDATE photo_checks SET state=?,reviewed_by=?,reviewed_at=? WHERE id=?',
               (state, user['id'], now, proof_id))
    return {'state': state}


def dispatch(db, method, path, token, data):
    now = now_ms()
    if method == 'GET' and path == '/api/health':
        return {'status': 'ok'}
    if method == 'POST' and path == '/api/register':
        user = create_account(db, trimmed(data, 'username', 24), trimmed(data, 'name', 24), data.get('password'))
        return start_session(db, user, now)
    if method == 'POST' and path == '/api/login':
        username = trimmed(data, 'username', 24)
        password = data.get('password')
        if not isinstance(password, str) or len(password) > 64:
            raise ApiError(400, '密码格式不正确')
        user = db.execute('SELECT * FROM users WHERE username=?', (username,)).fetchone()
        candidate = hash_password(password, user['salt'] if user else bytes(16))
        if user is None or not hmac.compare_digest(candidate, user['password_hash']):
            raise ApiError(401, '账号或密码错误')
        return start_session(db, user, now)

    user = load_user(db, token, now)
    if method == 'GET' and path == '/api/events':
        return {'events': event_views(db, user, now), 'user': account_view(user) if user else None, 'now': now}
    if method == 'POST' and path == '/api/logout':
        require_role(user)
        db.execute('DELETE FROM sessions WHERE token_hash=?', (digest(token),))
        return {'ok': True}
    if method == 'POST' and path == '/api/events':
        require_role(user, 'admin')
        return {'id': insert_event(db, event_fields(data), source_fields(data), now)}
    if method == 'POST' and path == '/api/events/import':
        require_role(user, 'admin')
        return import_events(db, data, now)

    match = re.fullmatch(r'/api/events/([1-9]\d{0,14})(?:/([a-z-]+))?', path)
    if match:
        event_id = int(match[1])
        event = get_event(db, event_id)
        action = match[2]
        if method == 'PUT' and action is None:
            require_role(user, 'admin')
            version = integer(data, 'version', 1, 2**53 - 1)
            if event['cancelled'] or event['version'] != version:
                raise ApiError(409, '活动已更新或取消，请刷新后重试')
            fields = event_fields(data)
            if fields[-1] < active_count(db, event_id):
                raise ApiError(409, '名额不能少于已报名人数')
            db.execute('''UPDATE events SET title=?,location=?,description=?,category=?,start_at=?,end_at=?,
                          deadline=?,capacity=?,source_type=?,source_name=?,source_url=?,updated_at=?,version=version+1
                          WHERE id=?''', (*fields, *source_fields(data, event), now, event_id))
            db.execute('DELETE FROM nfc_passes WHERE event_id=?', (event_id,))
            return {'id': event_id}
        if method == 'GET' and action == 'proofs':
            require_role(user, 'admin')
            rows = db.execute('''SELECT p.id, p.submitted_at, p.state, u.name
                                 FROM photo_checks p JOIN users u ON p.student_id=u.id
                                 WHERE p.event_id=? ORDER BY p.id DESC''', (event_id,))
            return {'proofs': [dict(row) for row in rows]}
        if method == 'POST' and action in {'cancel', 'register', 'unregister', 'photo', 'nfc-pass', 'nfc-check', 'feedback'}:
            return post_event_action(db, user, event, action, data, now)

    match = re.fullmatch(r'/api/proofs/([1-9]\d{0,14})/(image|review)', path)
    if match:
        require_role(user, 'admin')
        proof_id = int(match[1])
        if method == 'GET' and match[2] == 'image':
            row = db.execute('SELECT image FROM photo_checks WHERE id=?', (proof_id,)).fetchone()
            if row is None:
                raise ApiError(404, '签到照片不存在')
            return row['image']
        if method == 'POST' and match[2] == 'review':
            return review_proof(db, user, proof_id, data, now)
    raise ApiError(404, '接口不存在')


class Handler(BaseHTTPRequestHandler):
    def setup(self):
        self.request.settimeout(15)
        super().setup()

    def read_json(self):
        try:
            length = int(self.headers.get('Content-Length', '0'))
        except ValueError as exc:
            raise ApiError(400, '无效的请求长度') from exc
        if not 0 <= length <= PHOTO_LIMIT * 4 // 3 + 1024:
            raise ApiError(413, '请求内容过大')
        if length == 0:
            return {}
        try:
            data = json.loads(self.rfile.read(length))
        except (ValueError, RecursionError) as exc:
            raise ApiError(400, '请求格式无效') from exc
        if not isinstance(data, dict):
            raise ApiError(400, '请求格式无效')
        return data

    def handle_api(self):
        try:
            auth = self.headers.get('Authorization', '')
            if auth and not re.fullmatch(r'Bearer [A-Za-z0-9_-]{43}', auth):
                raise ApiError(401, '登录凭证无效')
            path = urlsplit(self.path).path
            data = {} if self.command == 'GET' else self.read_json()
            with closing(connect(self.server.database)) as db, db:
                if self.command != 'GET':
                    db.execute('BEGIN IMMEDIATE')
                result = dispatch(db, self.command, path, auth[7:], data)
            self.respond(200, result)
        except ApiError as exc:
            self.respond(exc.status, {'message': str(exc)})
        except (ConnectionError, TimeoutError):
            return
        except sqlite3.OperationalError:
            logging.exception('Database error')
            self.respond(503, {'message': '共享服务暂时不可用，请稍后重试'})
        except Exception:
            logging.exception('Request failed')
            self.respond(500, {'message': '共享服务处理失败'})

    do_GET = do_POST = do_PUT = handle_api

    def respond(self, status, result):
        binary = isinstance(result, bytes)
        content = result if binary else json.dumps(result, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header('Content-Type', 'image/jpeg' if binary else 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(content)))
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.end_headers()
        try:
            self.wfile.write(content)
        except (ConnectionError, TimeoutError):
            pass


def make_server(host, port, database):
    server = ThreadingHTTPServer((host, port), Handler)
    server.database = database
    return server


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--database', type=Path, default=Path('tmp/campus-server.sqlite3'))
    parser.add_argument('--host', default='127.0.0.1')
    parser.add_argument('--port', type=int, default=8765)
    parser.add_argument('--create-admin', metavar='USERNAME')
    args = parser.parse_args()
    args.database.parent.mkdir(parents=True, exist_ok=True)
    initialize(args.database)
    if args.create_admin:
        password = getpass.getpass('Admin password: ')
        if password != getpass.getpass('Confirm password: '):
            parser.error('Passwords do not match')
        with closing(connect(args.database)) as db, db:
            try:
                create_account(db, args.create_admin, '管理员', password, 'admin')
            except ApiError as exc:
                parser.error(str(exc))
        print('Shared administrator created.')
        return
    with make_server(args.host, args.port, args.database) as server:
        print(f'CampusEvents shared server: http://{args.host}:{server.server_port}', flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == '__main__':
    main()
