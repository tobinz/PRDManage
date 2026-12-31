package com.prdmanage.module.integration;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Evidence before grouping. Only the array index, never a row digest, identifies a source line. */
public record OaFieldRow(int sourceLine, Map<String,Value> values, boolean rejected) {
    public OaFieldRow {
        if (sourceLine < 1) throw new IllegalArgumentException("OA 来源行号无效");
        values = Map.copyOf(values);
    }

    public String rawDanh() { return values.getOrDefault("danh", Value.MISSING).text(); }

    public static List<Line> forDocument(List<OaFieldRow> rows, List<Integer> positions) {
        var result = new java.util.ArrayList<Line>(positions.size());
        for (int position : positions) {
            if (position < 1 || position > rows.size()) throw new IllegalStateException("OA 原行不存在");
            var row = rows.get(position - 1);
            if (row.sourceLine() != position) throw new IllegalStateException("OA 原行位置不一致");
            result.add(new Line(result.size() + 1, row));
        }
        return List.copyOf(result);
    }

    public enum Kind { MISSING, NULL, STRING, NUMBER, BOOLEAN, OBJECT, ARRAY, CONFLICT }

    public record Variant(String originalKey, int occurrenceNo, Kind kind, String text) {
        public Variant {
            Objects.requireNonNull(originalKey);
            if (occurrenceNo < 1 || kind == Kind.MISSING || kind == Kind.CONFLICT)
                throw new IllegalArgumentException("无效 OA 原键变体");
            validate(kind, text);
        }
        @Override public String toString() { return "Variant[" + kind + "]"; }
    }

    public record Value(Kind kind, String text, List<Variant> variants) {
        public static final Value MISSING = new Value(Kind.MISSING, null, List.of());

        public Value {
            variants = List.copyOf(variants);
            validate(kind, text);
            if (kind == Kind.CONFLICT && variants.size() < 2)
                throw new IllegalArgumentException("OA 冲突缺少原键变体");
        }
        @Override public String toString() { return "Value[" + kind + "]"; }
    }

    private static void validate(Kind kind, String text) {
        Objects.requireNonNull(kind);
        boolean absent = kind == Kind.MISSING || kind == Kind.NULL || kind == Kind.CONFLICT;
        if (absent != (text == null)) throw new IllegalArgumentException("OA 原值和字段类型不匹配");
    }

    public record Line(int detailNo, OaFieldRow row) {
        public Line {
            if (detailNo < 1) throw new IllegalArgumentException("OA 单内行次无效");
            Objects.requireNonNull(row);
        }
    }
}
