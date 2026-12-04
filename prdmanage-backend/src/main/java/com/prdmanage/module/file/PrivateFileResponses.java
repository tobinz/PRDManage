package com.prdmanage.module.file;

import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.system.SecurityAuditEvents;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

@Component
public class PrivateFileResponses {

    private final FileReadService reads;
    private final ImagePreview images;
    private final SecurityAuditEvents audit;

    PrivateFileResponses(FileReadService reads, ImagePreview images, SecurityAuditEvents audit) {
        this.reads = reads;
        this.images = images;
        this.audit = audit;
    }

    public ResponseEntity<InputStreamResource> download(CurrentUser actor, long fileId) {
        var file = reads.open(actor, fileId, false);
        try {
            audit.download(actor.id(), fileId);
            return secureResponse(MediaType.APPLICATION_OCTET_STREAM, disposition("attachment", file.originalName()))
                    .contentLength(file.sizeBytes()).body(new InputStreamResource(file.content()));
        } catch (RuntimeException | Error failure) {
            try {
                file.content().close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    public ResponseEntity<byte[]> preview(CurrentUser actor, long fileId) {
        var file = reads.open(actor, fileId, true);
        byte[] preview = images.reencode(file.content());
        String name = file.originalName().replaceFirst("\\.[^.]+$", "") + ".png";
        return secureResponse(MediaType.IMAGE_PNG, disposition("inline", name))
                .header("Content-Security-Policy", "sandbox; default-src 'none'").body(preview);
    }

    private static ResponseEntity.BodyBuilder secureResponse(MediaType type, String disposition) {
        return ResponseEntity.ok().contentType(type).header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition).cacheControl(CacheControl.noStore().cachePrivate());
    }

    private static String disposition(String type, String name) {
        return ContentDisposition.builder(type).filename(name, StandardCharsets.UTF_8).build().toString();
    }
}
