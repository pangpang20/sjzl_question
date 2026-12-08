package com.sjzl.platform.security;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 行级过滤（数据级权限）：辖区 + 数据分级上限 + 时间窗。
 *
 * <p>列表接口对越权记录静默过滤（返回空/子集而非报错），详情接口由
 * {@link PermissionEvaluator#requireAccess} 显式 403。</p>
 */
public class RowLevelFilter {

    /** 记录是否落在用户的时间窗内。 */
    public static boolean outOfTimeWindow(UserPrincipal principal, ScopedRecord record) {
        if (record.createdAt() == null) {
            return false;
        }
        LocalDateTime threshold = LocalDateTime.now().minusDays(principal.timeWindowDays());
        return record.createdAt().isBefore(threshold);
    }

    public boolean visible(UserPrincipal principal, ScopedRecord record) {
        if (principal == null || record == null) {
            return false;
        }
        if (record.classification() > principal.maxClassification()) {
            return false;
        }
        if (!principal.role().allJurisdictions() && !principal.jurisdiction().equals(record.jurisdiction())) {
            return false;
        }
        return !outOfTimeWindow(principal, record);
    }

    public <T extends ScopedRecord> List<T> filter(UserPrincipal principal, List<T> rows) {
        List<T> result = new ArrayList<>();
        if (rows == null) {
            return result;
        }
        for (T row : rows) {
            if (visible(principal, row)) {
                result.add(row);
            }
        }
        return result;
    }
}