package com.prdmanage.module.file;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.system.SecurityAuditEvents;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class PrivateFileResponsesTest {
    @Test
    void closesOpenDownloadWhenAuditCannotBeWritten() throws Exception {
        var actor = new CurrentUser(1, "fixture", "验收人员", false);
        var reads = mock(FileReadService.class);
        var audits = mock(SecurityAuditEvents.class);
        var content = mock(InputStream.class);
        var failure = new DataAccessResourceFailureException("模拟审核写入失败");
        when(reads.open(actor, 7, false)).thenReturn(new FileReadService.ReadableFile("fixture.bin", 3, content));
        doThrow(failure).when(audits).download(actor.id(), 7);

        var responses = new PrivateFileResponses(reads, mock(ImagePreview.class), audits);
        assertThatThrownBy(() -> responses.download(actor, 7)).isSameAs(failure);
        verify(content).close();
    }
}
