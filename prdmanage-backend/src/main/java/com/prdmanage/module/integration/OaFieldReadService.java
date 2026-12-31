package com.prdmanage.module.integration;

import com.prdmanage.common.ApiException;
import com.prdmanage.common.CurrentUser;
import com.prdmanage.module.performance.review.ReviewOaNodeCheckService;
import com.prdmanage.module.system.SystemChecks;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Called only after the issue or support service authorizes this exact source. */
@Service
@Transactional(readOnly = true)
public class OaFieldReadService {
    private final OaFieldDocumentMapper documents;
    private final ReviewOaNodeCheckService nodes;

    public OaFieldReadService(OaFieldDocumentMapper documents, ReviewOaNodeCheckService nodes) {
        this.documents = documents;
        this.nodes = nodes;
    }

    public OaFieldViews.Batches batches(String flow, long objectId, int pageNum, int pageSize) {
        var page = SystemChecks.page(pageNum, pageSize);
        String danh = documents.source(flow, objectId);
        if (danh == null) throw missing();
        return documents.batches(flow, danh, objectId, page);
    }

    public OaFieldViews.Rows rows(CurrentUser actor, String flow, long objectId, long runId, int pageNum, int pageSize) {
        var page = SystemChecks.page(pageNum, pageSize);
        String danh = documents.source(flow, objectId);
        if (danh == null) throw missing();
        int total = documents.size(flow, danh, objectId, runId);
        if (total == 0) throw missing();
        var items = documents.lines(flow, runId, danh, page.offset(), page.size()).stream()
                .map(line -> new OaFieldViews.Row(line.row().sourceLine(), line.detailNo(),
                        OaFieldCatalog.fields(flow).stream().map(field -> {
                            var v = line.row().values().get(field.column());
                            var variants = v.variants().stream().map(x -> new OaFieldViews.Variant(
                                    x.originalKey(), x.occurrenceNo(), x.kind().name(), x.text())).toList();
                            return new OaFieldViews.Field(field.key(), field.label(), v.kind().name(), v.text(), variants);
                        }).toList())).toList();
        return new OaFieldViews.Rows(items, total, page.number(), page.size(),
                nodes.check(actor, flow, danh, objectId, runId));
    }

    private static ApiException missing() {
        return new ApiException(HttpStatus.NOT_FOUND, "OA_SOURCE_NOT_FOUND", "没有对应的 OA 来源批次");
    }
}
