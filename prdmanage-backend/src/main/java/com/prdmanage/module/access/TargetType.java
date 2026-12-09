package com.prdmanage.module.access;

public enum TargetType {
    RD_PROJECT,
    RD_TASK,
    ISSUE,
    PRESALES_SUPPORT,
    INTEGRATION_PROJECT,
    INTEGRATION_TASK,
    HARDWARE_PRODUCT,
    SOFTWARE_PRODUCT,
    DEVICE_MODEL,
    PERFORMANCE_ADJUSTMENT;

    public boolean supportsDocuments() {
        return switch (this) {
            case RD_PROJECT, RD_TASK, ISSUE, PRESALES_SUPPORT, INTEGRATION_PROJECT, INTEGRATION_TASK,
                 HARDWARE_PRODUCT, SOFTWARE_PRODUCT, DEVICE_MODEL -> true;
            case PERFORMANCE_ADJUSTMENT -> false;
        };
    }
}
