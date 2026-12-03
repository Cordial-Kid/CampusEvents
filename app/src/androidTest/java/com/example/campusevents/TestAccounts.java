package com.example.campusevents;

import com.example.campusevents.bootstrap.AppGraph;
import com.example.campusevents.contract.common.ResultCode;
import com.example.campusevents.platform.effect.EffectKey;
import com.example.campusevents.platform.invalidation.ChangeTopic;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Only restores a test's original session; production account switching always authenticates. */
final class TestAccounts {
    static void restore(AppGraph graph, long userId) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<ResultCode> code = new AtomicReference<>();
        graph.platform.dataAccess().write(tx -> {
            tx.db().execSQL("UPDATE app_session SET currentUserId=?,epoch=epoch+1 WHERE singletonId=1", new Object[]{userId});
            tx.requestEffect(EffectKey.REMINDER_RECONCILE);
            tx.invalidate(ChangeTopic.SESSION, 0);
            return null;
        }).enqueue(result -> { code.set(result.code); done.countDown(); });
        assertTrue(done.await(15, TimeUnit.SECONDS));
        assertEquals(ResultCode.SESSION_CHANGED, code.get());
    }
}
