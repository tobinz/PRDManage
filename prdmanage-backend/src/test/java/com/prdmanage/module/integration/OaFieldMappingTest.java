package com.prdmanage.module.integration;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class OaFieldMappingTest {
    @Test
    void distinctNumericIdentifiersAndAliasesSurviveDoubleRounding() throws Exception {
        String a = "12345678901234567890.01", b = "12345678901234567890.02";
        assertThat(Double.parseDouble(a)).isEqualTo(Double.parseDouble(b));
        for (String flow : List.of("SER01", "BSCM04")) {
            String body = """
                    {"code":"0","data":[{"DANH":%1$s,"NODENAME":%1$s,"nodename":%2$s},
                    {"danh":%2$s},{"danh":"BAD","KEHMC":%1$s,"kehmc":%2$s}]}
                    """.formatted(a,b);
            var decoded = OaFieldDecoder.decode(JSON, flow, body.getBytes(StandardCharsets.UTF_8));
            for (int n = 0; n < 2; n++) {
                var row = decoded.rows().get(n);
                assertThat(row.rawDanh()).isEqualTo(n == 0 ? a : b);
                assertThat(row.values().get("danh").kind()).isEqualTo(OaFieldRow.Kind.NUMBER);
                assertThat(decoded.business().get(n).path("DANH").asText()).isEqualTo(row.rawDanh());
            }
            var node = decoded.rows().getFirst().values().get("nodename");
            assertThat(node.variants()).extracting(OaFieldRow.Variant::text).containsExactly(a,b);
            var evidence = com.prdmanage.module.performance.review.ReviewOaEvidence.parse008(flow,
                    JSON.createArrayNode().add(decoded.business().get(0)));
            assertThat(evidence.node()).isNull();
            assertThat(evidence.quality()).isEqualTo("CONFLICT");
            assertThat(decoded.rows().get(2).rejected()).isTrue();
            var failure = JSON.readTree(decoded.business().get(2).toString());
            assertThat(failure.path("KEHMC").asText()).isEqualTo(a);
            assertThat(failure.path("kehmc").asText()).isEqualTo(b);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void mixedNodeTypesRemainConflictingEvenWhenTheirTextMatches() throws Exception {
        String raw = """
                {"code":"0","data":[{"danh":"A","NODENAME":1,"nodename":"1"}]}
                """;
        var rows = OaFieldDecoder.decode(JSON, "COM04", raw.getBytes(StandardCharsets.UTF_8));
        assertThat(com.prdmanage.module.performance.review.ReviewOaEvidence.parse008("COM04", rows.business()).quality())
                .isEqualTo("CONFLICT");
    }

    @Test
    void mapsEveryWorkbookPositionOnce() throws Exception {
        var expected = JSON.readTree(Path.of("../specs/009-audit-oa-fields/e2e/fields-009.json").toFile());
        assertThat(expected.size()).isEqualTo(5);
        var names = new HashSet<String>();
        for (var entry : expected.properties()) {
            String flow = entry.getKey();
            var fields = OaFieldCatalog.fields(flow);
            assertThat(fields).hasSize(entry.getValue().size());
            int position = 0;
            for (var sample : entry.getValue()) {
                var field = fields.get(position++);
                assertThat(field.key()).isEqualTo(sample.get("key").textValue());
                assertThat(field.cell()).isEqualTo(sample.get("cell").textValue());
                assertThat(field.label()).isEqualTo(sample.get("label").textValue());
                String name = field.column();
                assertThat(name).isEqualTo(sample.path("key").textValue().toLowerCase(Locale.ROOT));
                assertThat(names.add(flow+"."+name)).isTrue();
            }
            assertThatThrownBy(() -> OaFieldCatalog.fields("BUD04")).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(names).hasSize(75);
    }

    @Test
    void preservesCaseCollisionsPositionsAndOriginalTypes(CapturedOutput log) throws Exception {
        var raw = """
            {"code":"0","data":[{"DaNh":"A","shenqrq":null,"NODENAME":"left","nodename":"right",
            "TJRQ05D":"  009-SECRET  ","TJRQ05":12345678901234567890.0001,"KEHMC":false,
            "QICR":"","SHENQR":"  ","Renwclr":{"a":3.100,"b":[true]}},{"danh":"A"}]}
            """;
        var result = OaFieldDecoder.decode(JSON, "SER01", raw.getBytes(StandardCharsets.UTF_8));
        var rows = result.rows();
        assertThat(rows).hasSize(2);
        var values = rows.getFirst().values();
        assertThat(values).hasSize(15);
        for (var item : Map.of("tjrq05d","  009-SECRET  ","tjrq05","12345678901234567890.0001",
                "kehmc","false","qicr","","shenqr","  ","renwclr","{\"a\":3.100,\"b\":[true]}").entrySet()) {
            String text = values.get(item.getKey()).text();
            assertThat(text).isEqualTo(item.getValue());
        }
        for (var item : Map.of("nodename","CONFLICT","shenqrq","NULL","yujwcrq","MISSING","kehmc","BOOLEAN").entrySet()) {
            Object kind = values.get(item.getKey()).kind();
            assertThat(kind.toString()).isEqualTo(item.getValue());
        }
        List<?> variants = values.get("nodename").variants();
        assertThat(variants).hasSize(2);
        int second = rows.get(1).sourceLine();
        assertThat(second).isEqualTo(2);
        assertThat(log.getAll()).doesNotContain("009-SECRET");
    }

    @Test
    void rejectedDocumentsKeepBothKeysForRestrictedFailureEvidence() throws Exception {
        var raw = """
                {"code":"0","data":[{"DaNh":"A","DANH":"B"},{"danh":"D","KEHMC":"A","kehmc":"B"}]}
                """;
        var result = OaFieldDecoder.decode(JSON, "SER01", raw.getBytes(StandardCharsets.UTF_8));
        assertThat(result.rows()).allMatch(OaFieldRow::rejected);
        assertThat(result.business().get(0).required("DaNh").asText()).isEqualTo("A");
        assertThat(result.business().get(0).required("DANH").asText()).isEqualTo("B");
        assertThat(result.business().get(1).required("KEHMC").asText()).isEqualTo("A");
        assertThat(result.business().get(1).required("kehmc").asText()).isEqualTo("B");
    }
}
