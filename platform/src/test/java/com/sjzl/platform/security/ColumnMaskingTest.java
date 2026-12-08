package com.sjzl.platform.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 列级权限：字段敏感级别高于用户分级上限时统一掩码，且各角色差异可断言。 */
class ColumnMaskingTest {

    private final MaskingService masking = new MaskingService();

    private static final UserPrincipal CUSTOMS = UserPrincipal.of("customs01", "陈关员", Role.CUSTOMS_TAX, "宁波");
    private static final UserPrincipal ALGO = UserPrincipal.of("algo01", "周算", Role.ALGO_ENGINEER, "深圳");
    private static final UserPrincipal DATA_ADMIN = UserPrincipal.of("dataadmin01", "赵数", Role.DATA_ADMIN, "宁波");

    @Test
    void lowerClearanceMasksCoreFields() {
        assertThat(masking.mask("13857410001", Sensitivity.PHONE, CUSTOMS))
                .isEqualTo("138****0001");
        // 分级 3 对海关业务人员可见
        assertThat(masking.mask("陈海", Sensitivity.LEGAL_REP, CUSTOMS)).isEqualTo("陈海");
    }

    @Test
    void engineeringRoleOnlySeesLevelTwoAndBelow() {
        // 分级 2（内部）可见
        assertThat(masking.mask("91330200MA2AB1CD3X", Sensitivity.USCC, ALGO))
                .isEqualTo("91330200MA2AB1CD3X");
        // 分级 3、4 被掩码
        assertThat(masking.mask("陈海", Sensitivity.LEGAL_REP, ALGO)).isEqualTo("陈**");
        assertThat(masking.mask("2560000.00", Sensitivity.AMOUNT, ALGO)).isEqualTo("***");
        assertThat(masking.mask("13857410001", Sensitivity.PHONE, ALGO)).isEqualTo("138****0001");
    }

    @Test
    void dataAdminSeesAllLevels() {
        assertThat(masking.mask("13857410001", Sensitivity.PHONE, DATA_ADMIN)).isEqualTo("13857410001");
        assertThat(masking.mask("陈海", Sensitivity.LEGAL_REP, DATA_ADMIN)).isEqualTo("陈海");
        assertThat(masking.mask("2560000.00", Sensitivity.AMOUNT, DATA_ADMIN)).isEqualTo("2560000.00");
    }

    @Test
    void legalRepAndPhoneMaskingKeepsRecognizablePrefix() {
        assertThat(masking.mask("宁波海升进出口有限公司", Sensitivity.NAME, ALGO))
                .isEqualTo("宁波海升进出口有限公司");
        assertThat(masking.mask("宁波市北仑区港东大道18号", Sensitivity.ADDRESS, ALGO))
                .isEqualTo("宁波市北仑区港东大道18号");
        assertThat(masking.mask("陈海", Sensitivity.LEGAL_REP, ALGO)).isEqualTo("陈**");
        assertThat(masking.mask("13857410001", Sensitivity.PHONE, ALGO)).isEqualTo("138****0001");
    }

    @Test
    void visibleIsFalseExactlyWhenLevelExceedsClearance() {
        for (Sensitivity sensitivity : Sensitivity.values()) {
            assertThat(masking.visible(sensitivity, CUSTOMS))
                    .isEqualTo(sensitivity.level() <= CUSTOMS.maxClassification());
        }
    }
}