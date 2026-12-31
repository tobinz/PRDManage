package com.prdmanage.module.integration;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Workbook order is part of the source contract. Only these identifiers are used in SQL. */
public final class OaFieldCatalog {
    private OaFieldCatalog() {}

    public record Field(String cell, String key, String label) {
        public String column() { return key.toLowerCase(Locale.ROOT); }
    }

    private static final Map<String, List<Field>> FIELDS = Map.of(
            "COM04", List.of(
                new Field("C8", "danh", "单号"),
                new Field("D8", "nodename", "当前处理节点"),
                new Field("E8", "shenqrq", "申请日期"),
                new Field("F8", "renwumc", "任务名称"),
                new Field("G8", "zerenren", "责任人"),
                new Field("H8", "renwums", "任务描述"),
                new Field("I8", "jihuawcrq", "计划完成日期"),
                new Field("J8", "shijiwcsj", "实际完成时间"),
                new Field("K8", "renwuwcqk", "任务完成情况"),
                new Field("L8", "wanchengzt", "任务完成状态"),
                new Field("M8", "tjrq02", "02节点提交时间"),
                new Field("N8", "guidzt", "归档状态"),
                new Field("O8", "guidrq", "归档日期")),
            "SER01", List.of(
                new Field("C14", "danh", "单号"),
                new Field("D14", "nodename", "当前处理节点"),
                new Field("E14", "shenqrq", "申请日期"),
                new Field("F14", "qicr", "起草人"),
                new Field("G14", "shenqr", "申请人"),
                new Field("H14", "kehmc", "客户名称"),
                new Field("I14", "renwclr", "任务处理人"),
                new Field("J14", "kefxqms", "客服需求描述"),
                new Field("K14", "yijian_rwfzr", "任务负责人意见"),
                new Field("L14", "baogao1", "报告"),
                new Field("M14", "liuczt", "归档状态"),
                new Field("N14", "guidrq", "归档日期"),
                new Field("O14", "tjrq05", "05节点提交时间（针对历史流程）"),
                new Field("P14", "tjrq05D", "05D节点提交时间"),
                new Field("Q14", "yujwcrq", "预计完成日期")),
            "BSAL05", List.of(
                new Field("C11", "danh", "单号"),
                new Field("D11", "shenqrq", "申请日期"),
                new Field("E11", "kehumc", "客户"),
                new Field("F11", "jinchangqr", "实施进场需确认"),
                new Field("G11", "ruanjssnr", "软件实施内容描述"),
                new Field("H11", "jihrjdzrq", "计划软件定制需求交付日期"),
                new Field("I11", "ruanjfzr", "软件负责人"),
                new Field("J11", "chulsm", "处理说明"),
                new Field("K11", "nodename", "当前处理节点"),
                new Field("L11", "tijsj", "06软件处理节点提交时间")),
            "BSCM04", List.of(
                new Field("C20", "danh", "单号"),
                new Field("D20", "nodename", "当前处理节点"),
                new Field("E20", "shenqrq", "申请日期"),
                new Field("F20", "qicr", "起草人"),
                new Field("G20", "shenqr", "申请人"),
                new Field("H20", "yunwjc", "运维进场"),
                new Field("I20", "yujjcrq", "要求完成日期"),
                new Field("J20", "kehmc", "客户名称"),
                new Field("K20", "chanpxh", "产品型号"),
                new Field("L20", "yujwcrq", "预计完成日期"),
                new Field("M20", "xiangxms", "需求/故障/现象/描述"),
                new Field("N20", "xiangmjb", "项目级别"),
                new Field("O20", "wentclgcs", "指派问题处理工程师"),
                new Field("P20", "yunwcl", "运维能自行处理"),
                new Field("Q20", "xiugdm", "修改代码或结构"),
                new Field("R20", "renwulx", "任务类型"),
                new Field("S20", "dingzhidjlx", "定制对接类型"),
                new Field("T20", "chuliwent02", "产品型号及版本"),
                new Field("U20", "chuliwent03", "处理结果说明"),
                new Field("V20", "shijwcrq", "实际完成日期"),
                new Field("W20", "liuczt", "归档状态"),
                new Field("X20", "guidrq", "归档日期")),
            "SER02", List.of(
                new Field("C17", "danh", "单号"),
                new Field("D17", "nodename", "当前处理节点"),
                new Field("E17", "shenqrq", "申请日期"),
                new Field("F17", "qicr", "起草人"),
                new Field("G17", "shenqr", "申请人"),
                new Field("H17", "yonghmc", "用户名称"),
                new Field("I17", "kehxqms", "客服需求描述"),
                new Field("J17", "gongcscl", "工程师处理"),
                new Field("K17", "yj", "意见"),
                new Field("L17", "fuwry", "服务人员"),
                new Field("M17", "weihzj1", "维护总结"),
                new Field("N17", "liuczt", "归档状态"),
                new Field("O17", "guidrq", "归档日期"),
                new Field("P17", "tjrq05", "05节点提交时间"),
                new Field("Q17", "yujwcrq", "预计完成日期")));

    public static List<Field> fields(String workflow) {
        var fields = FIELDS.get(workflow);
        if (fields == null) throw new IllegalArgumentException("不支持的 OA 流程");
        return fields;
    }

    public static String table(String workflow) {
        return switch (workflow) {
            case "COM04" -> "t_oa_field_com04";
            case "SER01" -> "t_oa_field_ser01";
            case "BSAL05" -> "t_oa_field_bsal05";
            case "BSCM04" -> "t_oa_field_bscm04";
            case "SER02" -> "t_oa_field_ser02";
            default -> throw new IllegalArgumentException("不支持的 OA 流程");
        };
    }
}
