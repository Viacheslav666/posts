package ru.posts.scheduler.cover;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import ru.posts.cover.CoverApplyService;

class CoverApplySchedulerTest {

    @Test
    void applyDueDelegatesToService() {
        CoverApplyService service = mock(CoverApplyService.class);
        when(service.applyDue(5)).thenReturn(2);
        new CoverApplyScheduler(service).applyDue();
        verify(service).applyDue(5);
    }
}
