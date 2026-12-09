package com.prdmanage.module.performance.adjustment;

import com.prdmanage.module.access.ObjectAccessAdapter;
import com.prdmanage.module.access.TargetType;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
class PerformanceAdjustmentAccessAdapter implements ObjectAccessAdapter {
    private final PerformanceAdjustmentMapper mapper;

    PerformanceAdjustmentAccessAdapter(PerformanceAdjustmentMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public TargetType targetType() {
        return TargetType.PERFORMANCE_ADJUSTMENT;
    }

    @Override
    public Optional<Target> find(long targetId, Lock lock) {
        return mapper.targetName(targetId, lock == Lock.SHARE).map(name -> new Target(name, false));
    }
}
