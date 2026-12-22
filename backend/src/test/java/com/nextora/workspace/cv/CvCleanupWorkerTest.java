package com.nextora.workspace.cv;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CvCleanupWorkerTest {
    @Test
    void cleanupTickRetriesParserScratchEvenWithoutPendingDeletions() {
        var cvs = mock(CvService.class);
        var repository = mock(CvRepository.class);
        var deletion = mock(CvDeletionService.class);
        when(repository.pendingAfter(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.nullable(UUID.class))).thenReturn(java.util.List.of());
        var gate = mock(com.nextora.workspace.common.OwnerWorkGate.class);
        when(gate.state()).thenReturn(new com.nextora.workspace.common.OwnerWorkGate.WorkspaceState(1, false));
        var worker = new CvCleanupWorker(
                () -> UUID.fromString("00000000-0000-4000-8000-000000000001"), repository, deletion, cvs, gate);

        worker.scan();

        verify(cvs).retryParserCleanup();
        verifyNoInteractions(deletion);
    }
}
