package com.sjzl.platform.security;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** 数据级（行级）过滤：辖区 + 数据分级上限 + 时间窗。 */
class RowLevelFilterTest {

    private final RowLevelFilter filter = new RowLevelFilter();

    private static final UserPrincipal CUSTOMS = UserPrincipal.of("customs01", "陈关员", Role.CUSTOMS_TAX, "宁波");
    private static final UserPrincipal ANALYST = UserPrincipal.of("analyst01", "林析", Role.ANALYST, "上海");
    private static final UserPrincipal SECURITY = UserPrincipal.of("security01", "吴安", Role.SECURITY_OFFICER, "上海");
    private static final UserPrincipal ALGO = UserPrincipal.of("algo01", "周算", Role.ALGO_ENGINEER, "深圳");

    private static final class Row implements ScopedRecord {
        private final String jurisdiction;
        private final int classification;
        private final LocalDateTime createdAt;

        private Row(String jurisdiction, int classification, LocalDateTime createdAt) {
            this.jurisdiction = jurisdiction;
            this.classification = classification;
            this.createdAt = createdAt;
        }

        @Override
        public String jurisdiction() {
            return jurisdiction;
        }

        @Override
        public int classification() {
            return classification;
        }

        @Override
        public LocalDateTime createdAt() {
            return createdAt;
        }
    }

    @Test
    void jurisdictionIsScopedForNonGlobalRoles() {
        Row ningbo = new Row("宁波", 2, LocalDateTime.now().minusDays(10));
        Row shanghai = new Row("上海", 2, LocalDateTime.now().minusDays(10));

        assertThat(filter.visible(CUSTOMS, ningbo)).isTrue();
        assertThat(filter.visible(CUSTOMS, shanghai)).isFalse();
        assertThat(filter.visible(ANALYST, shanghai)).isTrue();
    }

    @Test
    void classificationCeilingFiltersRecords() {
        Row core = new Row("宁波", 4, LocalDateTime.now().minusDays(10));
        Row sensitive = new Row("宁波", 3, LocalDateTime.now().minusDays(10));

        assertThat(filter.visible(CUSTOMS, core)).isFalse();
        assertThat(filter.visible(CUSTOMS, sensitive)).isTrue();
        assertThat(filter.visible(SECURITY, core)).isTrue();
    }

    @Test
    void timeWindowFiltersStaleRecords() {
        Row stale = new Row("宁波", 2, LocalDateTime.now().minusDays(400));
        Row fresh = new Row("宁波", 2, LocalDateTime.now().minusDays(30));

        assertThat(filter.visible(CUSTOMS, stale)).isFalse();
        assertThat(filter.visible(CUSTOMS, fresh)).isTrue();
        assertThat(filter.visible(SECURITY, stale)).isTrue();
    }

    @Test
    void filterReturnsOnlyVisibleSubset() {
        Row visible = new Row("宁波", 2, LocalDateTime.now().minusDays(5));
        Row shenzhen = new Row("深圳", 2, LocalDateTime.now().minusDays(5));
        Row otherJurisdiction = new Row("上海", 2, LocalDateTime.now().minusDays(5));
        Row tooClassified = new Row("宁波", 4, LocalDateTime.now().minusDays(5));

        assertThat(filter.filter(CUSTOMS, java.util.List.of(visible, shenzhen, otherJurisdiction, tooClassified)))
                .containsExactly(visible);
        assertThat(filter.filter(ALGO, java.util.List.of(visible, shenzhen, otherJurisdiction, tooClassified)))
                .containsExactly(shenzhen);
    }
}