package com.sjzl.platform.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sjzl.platform.auth.DemoAccountStore;
import com.sjzl.platform.auth.JwtTokenService;
import com.sjzl.platform.security.PermissionEvaluator;
import com.sjzl.platform.security.PermissionInterceptor;
import com.sjzl.platform.security.Role;
import com.sjzl.platform.security.UserPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.method.HandlerMethod;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 报表接口：401/403/400 语义 + summary/detail/export 契约 + CSV 头/BOM/列序（T3）。 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "sjzl.security.enabled=true")
class ReportControllerTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void requestsWithoutTokenAreRejectedWith401() throws Exception {
        for (String path : new String[]{"/api/v1/reports/summary", "/api/v1/reports/detail", "/api/v1/reports/export"}) {
            mockMvc.perform(get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
        }
    }

    @Test
    void summaryReturnsRangeMetricsAndTrendForAuthorizedRole() throws Exception {
        String token = login("customs01");
        MvcResult result = mockMvc.perform(get("/api/v1/reports/summary")
                        .param("preset", "last30d")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated_at").isNotEmpty())
                .andExpect(jsonPath("$.range.preset").value("last30d"))
                .andExpect(jsonPath("$.metrics.record_count").isNumber())
                .andExpect(jsonPath("$.metrics.completed_count").isNumber())
                .andExpect(jsonPath("$.metrics.in_progress_count").isNumber())
                .andExpect(jsonPath("$.metrics.abnormal_count").isNumber())
                .andExpect(jsonPath("$.metrics.completion_rate").isNumber())
                .andExpect(jsonPath("$.trend").isArray())
                .andReturn();

        JsonNode body = objectMapper.readTree(
                new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
        JsonNode metrics = body.get("metrics");
        assertThat(metrics.get("record_count").asLong())
                .isEqualTo(metrics.get("completed_count").asLong()
                        + metrics.get("in_progress_count").asLong()
                        + metrics.get("abnormal_count").asLong());
        // 海关业务人员仅宁波辖区 + 180 天：种子数据含上海/深圳/杭州记录，可见量为授权范围内子集
        assertThat(metrics.get("record_count").asLong()).isPositive();
        assertThat(body.get("trend").size()).isEqualTo(30);
    }

    @Test
    void customsTaxSeesOnlyItsJurisdictionWhileAdminSeesAll() throws Exception {
        String customs = login("customs01");
        String admin = login("dataadmin01");
        long customsCount = recordCount(customs, "last30d");
        long adminCount = recordCount(admin, "last30d");
        assertThat(customsCount).isPositive();
        assertThat(adminCount).isGreaterThan(customsCount);
    }

    @Test
    void detailReturnsPagedRowsAndClampsPageSize() throws Exception {
        String token = login("dataadmin01");
        mockMvc.perform(get("/api/v1/reports/detail")
                        .param("preset", "last30d")
                        .param("page", "1")
                        .param("page_size", "2")
                        .param("sort_by", "record_count")
                        .param("sort_dir", "desc")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").isNumber())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.page_size").value(2))
                .andExpect(jsonPath("$.rows").isArray())
                .andExpect(jsonPath("$.rows[0].module").isNotEmpty())
                .andExpect(jsonPath("$.rows[0].status").isNotEmpty())
                .andExpect(jsonPath("$.rows[0].owner").isNotEmpty())
                .andExpect(jsonPath("$.rows[0].record_count").isNumber())
                .andExpect(jsonPath("$.rows[0].completion_rate").isNumber())
                .andExpect(jsonPath("$.rows[0].updated_at").isNotEmpty());

        mockMvc.perform(get("/api/v1/reports/detail")
                        .param("preset", "last30d")
                        .param("page_size", "999")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page_size").value(200));
    }

    @Test
    void hugePageReturnsEmptyRowsWith200InsteadOf500() throws Exception {
        String token = login("dataadmin01");
        mockMvc.perform(get("/api/v1/reports/detail")
                        .param("preset", "last30d")
                        .param("page", String.valueOf(Integer.MAX_VALUE))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(Integer.MAX_VALUE))
                .andExpect(jsonPath("$.rows").isArray())
                .andExpect(jsonPath("$.rows").isEmpty());
    }

    @Test
    void nullPeriodOverPeriodIsSerializedAsNullNotOmitted() throws Exception {
        String token = login("dataadmin01");
        MvcResult result = mockMvc.perform(get("/api/v1/reports/summary")
                        .param("start", "2099-01-01")
                        .param("end", "2099-01-01")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode metrics = objectMapper.readTree(
                new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).get("metrics");
        assertThat(metrics.has("period_over_period")).isTrue();
        assertThat(metrics.get("period_over_period").isNull()).isTrue();

        ReportViews.RowView row = new ReportViews.RowView("suspect", "待核查", "未指定", 1, 0, 1, 0,
                new BigDecimal("0.0"), null, LocalDateTime.now());
        JsonNode rowJson = objectMapper.readTree(objectMapper.writeValueAsString(row));
        assertThat(rowJson.has("period_over_period")).isTrue();
        assertThat(rowJson.get("period_over_period").isNull()).isTrue();
    }

    @Test
    void detailFilterByModuleAndStatusNarrowsRows() throws Exception {
        String token = login("dataadmin01");
        mockMvc.perform(get("/api/v1/reports/detail")
                        .param("preset", "last30d")
                        .param("module", "suspect")
                        .param("status", "completed")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[*].module").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("suspect"))))
                .andExpect(jsonPath("$.rows[*].status").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.is("已排除"))));
    }

    @Test
    void invalidParametersReturn400WithApiError() throws Exception {
        String token = login("dataadmin01");
        String[][] cases = {
                {"preset", "yearly"},
                {"start", "2026-12-10", "end", "2026-12-01"},
                {"start", "2026-12-10"},
                {"page", "0"},
                {"page", "abc"},
                {"page_size", "0"},
                {"sort_by", "bogus"},
                {"sort_dir", "up"},
                {"module", "bogus"},
                {"status", "乱写"},
                {"start", "2026/12/01", "end", "2026-12-02"}};
        for (String[] params : cases) {
            var request = get("/api/v1/reports/detail").header("Authorization", "Bearer " + token);
            for (int i = 0; i < params.length; i += 2) {
                request = request.param(params[i], params[i + 1]);
            }
            mockMvc.perform(request)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
        }
        mockMvc.perform(get("/api/v1/reports/summary").param("preset", "yearly")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    @Test
    void exportReturnsCsvWithBomHeadersAndColumnOrder() throws Exception {
        String token = login("dataadmin01");
        MvcResult result = mockMvc.perform(get("/api/v1/reports/export")
                        .param("preset", "last30d")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        String contentType = result.getResponse().getContentType();
        assertThat(contentType).isNotNull();
        assertThat(contentType.toLowerCase()).contains("text/csv").contains("utf-8");

        String disposition = result.getResponse().getHeader("Content-Disposition");
        assertThat(disposition).isNotNull();
        assertThat(disposition).matches("attachment; filename=\"report_\\d{8}_\\d{6}\\.csv\"");

        byte[] payload = result.getResponse().getContentAsByteArray();
        assertThat(payload[0]).isEqualTo((byte) 0xEF);
        assertThat(payload[1]).isEqualTo((byte) 0xBB);
        assertThat(payload[2]).isEqualTo((byte) 0xBF);

        String csv = new String(payload, 3, payload.length - 3, StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertThat(lines[0]).isEqualTo("业务模块,状态,负责人,记录数,完成数,处理中,异常数,完成率,环比变化,更新时间");
        assertThat(lines.length).isGreaterThan(1);
        for (int i = 1; i < lines.length; i++) {
            assertThat(lines[i].split(",", -1)).hasSize(10);
        }
    }

    @Test
    void exportHonorsCurrentFilters() throws Exception {
        String token = login("dataadmin01");
        MvcResult result = mockMvc.perform(get("/api/v1/reports/export")
                        .param("preset", "last30d")
                        .param("module", "release")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        byte[] payload = result.getResponse().getContentAsByteArray();
        String csv = new String(payload, 3, payload.length - 3, StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertThat(lines.length).isGreaterThan(1);
        for (int i = 1; i < lines.length; i++) {
            assertThat(lines[i]).startsWith("最小化发布,");
        }
    }

    /**
     * 6 类角色均已授予 report:read（Spec 要求），故 403 以「拒绝型 PermissionEvaluator」驱动
     * 权限中间件验证：已登录但无 report:read 时返回 403 + FORBIDDEN。
     */
    @Test
    void roleWithoutReportPermissionIsRejectedWith403() throws Exception {
        JwtTokenService tokenService = new JwtTokenService("test-secret", 3600, objectMapper);
        String token = tokenService.issue(UserPrincipal.of("analyst01", "林析", Role.ANALYST, "上海"));
        PermissionEvaluator denying = new PermissionEvaluator() {
            @Override
            public boolean allows(UserPrincipal principal, String resource) {
                return !"report:read".equals(resource);
            }
        };
        PermissionInterceptor interceptor = new PermissionInterceptor(tokenService, denying, objectMapper, true);
        ReportController controller = new ReportController(null);
        HandlerMethod handler = new HandlerMethod(controller,
                ReportController.class.getMethod("summary", String.class, String.class, String.class,
                        String.class, String.class, String.class));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/reports/summary");
        request.setRequestURI("/api/v1/reports/summary");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = interceptor.preHandle(request, response, handler);

        assertThat(allowed).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("FORBIDDEN");
    }

    @Test
    void allSixRolesReceiveReportPermissionAndMenu() throws Exception {
        String[] usernames = {"customs01", "analyst01", "algo01", "dataadmin01", "security01", "sysadmin01"};
        for (String username : usernames) {
            MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    Map.of("username", username, "password", DemoAccountStore.DEMO_PASSWORD))))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode body = objectMapper.readTree(
                    new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
            assertThat(body.get("permissions").toString()).contains("report:read");
            assertThat(body.get("menus").toString()).contains("数据报表").contains("\"/report\"");
        }
    }

    private long recordCount(String token, String preset) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/reports/summary")
                        .param("preset", preset)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(
                        new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
                .get("metrics").get("record_count").asLong();
    }

    private String login(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", username, "password", DemoAccountStore.DEMO_PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }
}