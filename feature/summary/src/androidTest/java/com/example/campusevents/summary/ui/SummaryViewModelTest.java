package com.example.campusevents.summary.ui;

import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.example.campusevents.contract.common.*;
import com.example.campusevents.contract.summary.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SummaryViewModelTest {
    @Test public void lateGenerationCannotLeakIntoAnotherStudentsDraft() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            ControlledApi api = new ControlledApi();
            SummaryViewModel model = new SummaryViewModel(api);
            model.load(1, false);
            model.editNotes("学生甲的私有笔记");
            model.generate(1);
            ResultCallback<String> late = api.generating;
            api.user = 3;
            model.identityChanged(1);
            late.onResult(ApiResult.ok("学生甲的私有摘要"));
            assertEquals(3, model.owner);
            assertEquals("", model.notes);
            assertEquals("", model.summary);
            assertFalse(model.busy);
            model.onCleared();
        });
    }

    @Test public void processRestorationKeepsDraftOnlyForItsOwner() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            ControlledApi api = new ControlledApi();
            SummaryViewModel original = new SummaryViewModel(api);
            original.load(1, false);
            original.editNotes("未保存的活动笔记");
            original.editSummary("未保存的摘要");
            Bundle state = new Bundle();
            original.saveState(state);
            original.onCleared();
            SummaryViewModel restored = new SummaryViewModel(api);
            restored.restore(state);
            assertFalse("Verify identity before exposing restored text", restored.ready);
            restored.load(1, false);
            assertEquals("未保存的摘要", restored.summary);
            assertTrue(restored.dirty);
            restored.onCleared();
            api.user = 3;
            SummaryViewModel other = new SummaryViewModel(api);
            other.restore(state);
            other.load(1, false);
            assertEquals("", other.summary);
            assertEquals(3, other.owner);
            other.onCleared();
        });
    }

    @Test public void savingSurvivesViewRecreationWithoutResubmitting() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            ControlledApi api = new ControlledApi();
            SummaryViewModel model = new SummaryViewModel(api);
            model.load(1, false);
            model.editNotes("笔记"); model.editSummary("摘要");
            model.save(1);
            model.cancelReads(); // Fragment's view is destroyed during rotation.
            model.load(1, false); // New view resumes while the same write is still in flight.
            model.save(1);
            assertEquals(1, api.saves);
            api.saving.onResult(ApiResult.ok(new ActivityNote(2, 1, "笔记", "摘要", 1, 100)));
            assertFalse(model.busy);
            assertFalse(model.dirty);
            assertEquals(1, model.version);
            model.onCleared();
        });
    }

    private static class ControlledApi implements ActivitySummaryApi {
        long user = 2;
        int saves;
        ResultCallback<String> generating;
        ResultCallback<ActivityNote> saving;
        public AsyncCall<ActivityNote> get(long eventId) {
            ActivityNote note = new ActivityNote(user, eventId, "", "", 0, 0);
            return callback -> { callback.onResult(ApiResult.ok(note)); return () -> {}; };
        }
        public AsyncCall<String> generate(long eventId, String notes) {
            // Intentionally deliver even after cancellation to verify the request guard itself.
            return callback -> { generating = callback; return () -> {}; };
        }
        public AsyncCall<ActivityNote> save(long eventId, String notes, String summary, long expectedVersion) {
            return callback -> { saves++; saving = callback; return () -> {}; };
        }
    }
}
