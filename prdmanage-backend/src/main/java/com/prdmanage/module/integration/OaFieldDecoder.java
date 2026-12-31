package com.prdmanage.module.integration;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prdmanage.module.integration.OaFieldRow.*;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Decode the response once, with the numeric lexeme still available to the source capture. */
public final class OaFieldDecoder {
    private OaFieldDecoder() {}

    public record Decoded(ArrayNode business, List<OaFieldRow> rows) {
        @Override public String toString() { return "Decoded[" + rows.size() + "]"; }
    }
    private record Entry(String key, Kind kind, String text, JsonNode node) {}

    public static Decoded decode(ObjectMapper json, String flow, byte[] body) throws IOException {
        var fields = OaFieldCatalog.fields(flow);
        var keys = new HashSet<String>();
        fields.forEach(f -> keys.add(f.column()));
        var business = json.createArrayNode();
        var rows = new ArrayList<OaFieldRow>();
        String source = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
        boolean ok = false, hasData = false;
        try (var p = json.getFactory().createParser(source)) {
            p.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            expect(p.nextToken(), JsonToken.START_OBJECT);
            while (p.nextToken() != JsonToken.END_OBJECT) {
                expect(p.currentToken(), JsonToken.FIELD_NAME);
                String name = p.currentName();
                var type = p.nextToken();
                if ("code".equals(name)) ok = type == JsonToken.VALUE_STRING && "0".equals(p.getText());
                else if ("data".equals(name)) {
                    expect(type, JsonToken.START_ARRAY);
                    hasData = true;
                    while (p.nextToken() != JsonToken.END_ARRAY) {
                        expect(p.currentToken(), JsonToken.START_OBJECT);
                        ObjectNode projected = business.addObject();
                        var items = readFields(json, source, p, keys, projected);
                        rows.add(assemble(flow, fields, rows.size()+1, items, projected));
                    }
                } else p.skipChildren();
            }
            if (p.nextToken() != null) throw new IOException("OA 回包存在多余内容");
        }
        if (!ok) throw new IllegalStateException("OA 业务响应失败，请核对流程配置及 OA 服务");
        if (!hasData) throw new IllegalStateException("OA 回包缺少 data 数组");
        return new Decoded(business, List.copyOf(rows));
    }

    private static void expect(JsonToken actual, JsonToken expected) throws IOException {
        if (actual != expected) throw new IOException("OA 响应结构不正确");
    }

    private static Map<String,List<Entry>> readFields(ObjectMapper json, String source, JsonParser p,
                                                     Set<String> keys, ObjectNode business) throws IOException {
        var items = new LinkedHashMap<String,List<Entry>>();
        while (p.nextToken() != JsonToken.END_OBJECT) {
            expect(p.currentToken(), JsonToken.FIELD_NAME);
            String name = p.currentName();
            String column = name.toLowerCase(Locale.ROOT);
            JsonToken token = p.nextToken();
            if (!keys.contains(column) || !StandardCharsets.US_ASCII.newEncoder().canEncode(name)) {
                business.set(name, json.readTree(p));
                continue;
            }
            Kind kind = switch (token) {
                case VALUE_NULL -> Kind.NULL;
                case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> Kind.NUMBER;
                case VALUE_TRUE, VALUE_FALSE -> Kind.BOOLEAN;
                case VALUE_STRING -> Kind.STRING;
                case START_OBJECT -> Kind.OBJECT;
                case START_ARRAY -> Kind.ARRAY;
                default -> throw new IOException("OA 字段内容不完整");
            };
            int start = (int) p.currentTokenLocation().getCharOffset();
            String value = token.isScalarValue() && kind != Kind.NULL ? p.getText() : null;
            JsonNode node = json.readTree(p);
            if (token.isStructStart()) value = source.substring(start, (int) p.currentLocation().getCharOffset());
            items.computeIfAbsent(column, k -> new ArrayList<>()).add(new Entry(name,kind,value,node));
        }
        return items;
    }

    private static OaFieldRow assemble(String flow, List<OaFieldCatalog.Field> fields, int index,
                                       Map<String,List<Entry>> items, ObjectNode business) {
        boolean rejected = false;
        Map<String,Value> values = new LinkedHashMap<>();
        for (var field : fields) {
            String column = field.column();
            var entries = items.get(column);
            if (entries == null) {
                values.put(column, Value.MISSING);
                continue;
            }
            var first = entries.getFirst();
            boolean conflict = entries.stream().anyMatch(e ->
                    e.kind != first.kind || !Objects.equals(first.text, e.text));
            List<Variant> variants = new ArrayList<>();
            for (var e : entries) {
                if (entries.size() > 1) variants.add(new Variant(e.key,variants.size()+1,e.kind,e.text));
                if (e.text != null && !StandardCharsets.UTF_8.newEncoder().canEncode(e.text)) rejected = true;
            }
            values.put(column, new Value(conflict ? Kind.CONFLICT : first.kind, conflict ? null : first.text, variants));
            boolean serviceDate = ("SER01".equals(flow) || "SER02".equals(flow)) && column.equals("yujwcrq");
            if (conflict && !serviceDate && !column.equals("nodename")) {
                rejected = true;
                // Preserve the original spellings for the existing restricted failure record.
            }
            project(business, column, entries, conflict, serviceDate);
        }
        return new OaFieldRow(index, values, rejected);
    }

    private static void project(ObjectNode business, String column, List<Entry> entries,
                                boolean conflict, boolean serviceDate) {
        var first = entries.getFirst();
        boolean identity = column.equals("danh") || column.equals("nodename");
        if (conflict || serviceDate && entries.size() > 1) {
            // Mixed types already establish a node/key conflict (e.g. 1 and "1").
            // Date validation must likewise continue to see the original JSON type.
            boolean typed = serviceDate || identity && entries.stream().anyMatch(e -> e.kind != first.kind);
            for (var entry : entries) {
                if (!typed && entry.kind == Kind.NUMBER) business.put(entry.key, entry.text);
                else business.set(entry.key, entry.node);
            }
            return;
        }
        // The independent columns retain NUMBER. Never group or compare nodes by a rounded double.
        String key = column.toUpperCase(Locale.ROOT);
        if (identity && first.kind == Kind.NUMBER && !first.text.equals(first.node.asText())) {
            business.put(key, first.text);
        } else business.set(key, first.node);
    }
}
