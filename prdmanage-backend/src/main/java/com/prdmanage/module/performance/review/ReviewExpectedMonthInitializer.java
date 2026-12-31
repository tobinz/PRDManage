package com.prdmanage.module.performance.review;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.prdmanage.module.system.OperationAudit;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Run after singleton creation and before the web server or background jobs can accept work. */
@Component
@ConditionalOnWebApplication
@ConditionalOnProperty(name="prdmanage.normal-web",havingValue="true")
final class ReviewExpectedMonthInitializer implements SmartInitializingSingleton {
    private final ReviewPeriodMapper periods;
    private final ReviewTypes dates;
    private final OperationAudit audit;
    private final TransactionTemplate tx;
    ReviewExpectedMonthInitializer(ReviewPeriodMapper periods,ReviewTypes dates,OperationAudit audit,
                                   PlatformTransactionManager transactions) {
        this.periods=periods;
        this.dates=dates;
        this.audit=audit;
        this.tx=new TransactionTemplate(transactions);
    }

    @Override public void afterSingletonsInstantiated() {
        tx.executeWithoutResult(status -> {
            var cut=periods.lockCutover();
            // Keep recorded scoring months for history. Starting the server is never an approval.
            if (cut.expectedFromMonth()!=null) return;
            var month=dates.current();
            if (!periods.initializeExpectedMonth(month)) throw ReviewErrors.conflict("预计日期启用月登记冲突");
            audit.record(null,"REVIEW_CUTOVER",1,"ENABLE_EXPECTED_DATE",
                    JsonNodeFactory.instance.objectNode().put("expectedFromMonth",month.toString())
                            .put("version",Long.toString(cut.version()+1)));
        });
    }
}
