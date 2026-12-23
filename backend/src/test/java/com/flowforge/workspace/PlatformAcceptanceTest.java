package com.flowforge.workspace;

import com.flowforge.common.ApiFailure;
import com.flowforge.dashboard.Dashboard;
import com.flowforge.execution.ExecutionWorker;
import com.flowforge.organisation.Organisation;
import com.flowforge.security.AccountPrincipal;
import com.flowforge.security.OpaqueTokens;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import com.flowforge.workflow.Workflows;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Transactional
@EnabledIfEnvironmentVariable(named="TEST_DB_URL",matches="(?i).*;databaseName=FlowForge_Test(?:;.*)?")
class PlatformAcceptanceTest {
    @Autowired Workspaces spaces;
    @Autowired Workflows workflows;
    @Autowired Organisation organisation;
    @Autowired Dashboard dashboard;
    @Autowired Invitations invitations;
    @Autowired OpaqueTokens tokens;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ExecutionWorker executionWorker;
    @Autowired com.flowforge.platform.ExecutionSettings executionSettings;
    @Autowired com.flowforge.platform.DatabaseBackups databaseBackups;
    @Autowired com.flowforge.platform.PlatformMonitoring monitoring;
    @Autowired com.flowforge.integration.IntegrationSchedules schedules;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        var key = Base64.getEncoder().encodeToString(new byte[32]);
        registry.add("JWT_SIGNING_KEY", () -> key);
        registry.add("APP_ENCRYPTION_KEY", () -> key);
        registry.add("APP_PUBLIC_URL", () -> "http://localhost:5173");
        registry.add("flowforge.integrations.schedule-poll-ms", () -> "3600000");
        registry.add("flowforge.monitoring.initial-delay-seconds", () -> "3600");
        registry.add("FLOWFORGE_METRICS_INTERVAL_SECONDS", () -> "10");
        registry.add("APP_INTEGRATION_LOCAL_HTTP_HOSTS", () -> "127.0.0.1");
        registry.add("spring.mail.host", () -> "127.0.0.1");
        registry.add("spring.mail.port", () -> System.getenv().getOrDefault("PHASE5_MAILPIT_SMTP_PORT", "1025"));
        registry.add("FLOWFORGE_MAIL_POLL_MS", () -> "3600000");
        registry.add("spring.flyway.url", () -> System.getenv("TEST_DB_URL"));
        registry.add("spring.flyway.user", () -> System.getenv().getOrDefault("TEST_DB_USERNAME", ""));
        registry.add("spring.flyway.password", () -> System.getenv().getOrDefault("TEST_DB_PASSWORD", ""));
    }

    @Test
    void monitoringCollectsRealSamplesAndLimitsAlertFrequency() throws InterruptedException {
        db.update("UPDATE platform_alert_rules SET enabled=1,threshold=0,cooldown_minutes=60,last_fired_at=NULL WHERE metric='HEAP_PERCENT'");
        int previous = db.queryForObject("SELECT COUNT(*) FROM platform_alert_events WHERE metric='HEAP_PERCENT'", Integer.class);
        monitoring.collect();
        assertEquals(previous + 1, db.queryForObject(
                "SELECT COUNT(*) FROM platform_alert_events WHERE metric='HEAP_PERCENT'", Integer.class));
        assertTrue(db.queryForObject("SELECT TOP (1) heap_percent FROM platform_metric_samples ORDER BY sampled_at DESC",
                Double.class) >= 0);
        // Wait for the next sample bucket so the rule cooldown is exercised independently of sample deduplication.
        Thread.sleep(10100 - Math.floorMod(System.currentTimeMillis(), 10000));
        monitoring.collect();
        assertEquals(previous + 1, db.queryForObject(
                "SELECT COUNT(*) FROM platform_alert_events WHERE metric='HEAP_PERCENT'", Integer.class));
    }

    @Test
    void scopesWorkflowsFoldersTagsFavouritesAndDashboard() {
        var owner=user();
        var viewer=user();
        var workspace=workspace(owner);
        var other=workspace(owner);
        var privateWorkflow=workflows.create(workspace,owner,input("Private", Workflows.Visibility.PRIVATE,null,List.of(),null));
        var folder=organisation.saveFolder(workspace,owner,null,new Organisation.Folder("Onboarding",null,null));
        var tag=organisation.saveTag(workspace,owner,null,new Organisation.Tag("HR","#7C3AED"));
        var shared=workflows.create(workspace,owner,input("Shared",Workflows.Visibility.SHARED,folder,List.of(tag),null));
        join(workspace,viewer,"VIEWER");
        var sharedId=id(shared.get("id"));
        var privateId=id(privateWorkflow.get("id"));

        assertEquals(1,dashboard.summary(workspace,viewer,30).workflows().get("total"));
        assertEquals(2,dashboard.summary(workspace,owner,30).workflows().get("total"));
        assertEquals(1,workflows.list(workspace,viewer,"",null,null,folder,List.of(tag),null,null,
                false,false,0,1,"updated").totalElements());
        assertEquals(404,code(() -> workflows.get(workspace,viewer,privateId)));
        assertEquals(404,code(() -> workflows.get(other,owner,sharedId)));
        assertEquals(403,code(() -> workflows.duplicate(workspace,viewer,sharedId)));
        assertEquals(404,code(() -> workflows.favourite(workspace,viewer,privateId,true)));
        workflows.collaborator(workspace,owner,privateId,viewer,true);
        assertEquals(2,dashboard.summary(workspace,viewer,30).workflows().get("total"));
        assertEquals("Private",workflows.get(workspace,viewer,privateId).get("name"));
        workflows.collaborator(workspace,owner,privateId,viewer,false);
        assertEquals(404,code(() -> workflows.get(workspace,viewer,privateId)));
        workflows.favourite(workspace,viewer,sharedId,true);
        workflows.favourite(workspace,viewer,sharedId,true);
        assertEquals(1,workflows.list(workspace,viewer,"",null,null,null,null,null,null,
                false,true,0,20,"updated").totalElements());
        var updated=workflows.update(workspace,owner,sharedId,input("Renamed",Workflows.Visibility.SHARED,folder,List.of(tag),0L));
        assertEquals("Renamed",updated.get("name"));
        assertEquals(409,code(() -> workflows.update(workspace,owner,sharedId,
                input("Old",Workflows.Visibility.SHARED,folder,List.of(tag),0L))));
        assertEquals(409,code(() -> workflows.lifecycle(workspace,owner,sharedId,"publish",1)));
        var duplicate=workflows.duplicate(workspace,owner,sharedId);
        assertEquals("Renamed (copy)",duplicate.get("name"));
        assertFalse((Boolean)duplicate.get("favourite"));
        workflows.lifecycle(workspace,owner,sharedId,"delete",1);
        assertEquals(0,workflows.list(workspace,viewer,"",null,null,null,null,null,null,
                false,true,0,20,"updated").totalElements());
        workflows.lifecycle(workspace,owner,sharedId,"restore",2);
        assertFalse((Boolean)workflows.get(workspace,owner,sharedId).get("active"));
        assertEquals(404,code(() -> workflows.tags(other,owner,sharedId,new Workflows.TagInput(List.of(tag),3L))));
        assertEquals(409,code(() -> organisation.deleteFolder(workspace,owner,folder)));
        assertEquals(400,code(() -> organisation.saveFolder(workspace,owner,folder,new Organisation.Folder("Cycle",folder,0L))));
        assertEquals(409,code(() -> organisation.saveFolder(workspace,owner,null,new Organisation.Folder("onboarding",null,null))));
        assertEquals(409,code(() -> organisation.saveTag(workspace,owner,null,new Organisation.Tag("hr","#7C3AED"))));
        organisation.deleteTag(workspace,owner,tag);
        assertEquals("[]", java.util.Objects.toString(workflows.get(workspace,owner,sharedId).get("tagsJson"), "[]"));
    }

    @Test
    void enforcesInvitationStateOwnershipAndArchive() {
        var owner=user();
        var invited=user();
        var stranger=user();
        var workspace=workspace(owner);
        assertEquals("ADMIN",spaces.get(workspace,owner).get("role"));
        invitations.create(workspace,owner,new Invitations.Invite(email(invited),Workspaces.Role.VIEWER));
        var invite=id(invitations.list(workspace,owner).getFirst().get("id"));
        var first=token(invite);
        assertEquals(404,code(() -> invitations.accept(stranger,new Invitations.Acceptance(first))));
        invitations.resend(workspace,owner,invite);
        assertEquals(404,code(() -> invitations.accept(invited,new Invitations.Acceptance(first))));
        var second=token(invite);
        assertEquals(workspace,invitations.accept(invited,new Invitations.Acceptance(second)));
        assertEquals(404,code(() -> invitations.accept(invited,new Invitations.Acceptance(second))));
        assertEquals(409,code(() -> spaces.member(workspace,owner,owner,null)));
        spaces.transfer(workspace,owner,new Workspaces.Transfer(invited,true));
        assertEquals(invited,id(spaces.get(workspace,owner).get("ownerId")));
        assertEquals("ADMIN",spaces.get(workspace,invited).get("role"));

        invitations.create(workspace,owner,new Invitations.Invite(email(stranger),Workspaces.Role.OPERATOR));
        var revoked=id(invitations.list(workspace,owner).stream().filter(row -> email(stranger).equals(row.get("email"))).findFirst().orElseThrow().get("id"));
        var revokedToken=token(revoked);
        invitations.revoke(workspace,owner,revoked);
        assertEquals(404,code(() -> invitations.accept(stranger,new Invitations.Acceptance(revokedToken))));
        invitations.create(workspace,owner,new Invitations.Invite(email(stranger),Workspaces.Role.OPERATOR));
        var expired=id(invitations.list(workspace,owner).stream().filter(row -> "PENDING".equals(row.get("status"))).findFirst().orElseThrow().get("id"));
        var expiredToken=token(expired);
        db.update("UPDATE workspace_invitations SET expires_at=DATEADD(minute,-1,SYSUTCDATETIME()) WHERE id=?",expired.toString());
        assertEquals(404,code(() -> invitations.accept(stranger,new Invitations.Acceptance(expiredToken))));
        spaces.archive(workspace,invited,true);
        assertEquals(409,code(() -> workflows.create(workspace,owner,input("Archived",Workflows.Visibility.SHARED,null,List.of(),null))));
        spaces.archive(workspace,invited,false);
        assertNull(spaces.get(workspace,owner).get("archivedAt"));
    }

    @Test
    void rejectsCrossWorkspaceHttpRequestsAndServesScopedPng() throws Exception {
        var member = user();
        var owner = user();
        var inaccessible = workspace(owner);
        var own = workspace(member);
        var workflow = id(workflows.create(inaccessible,owner,
                input("Foreign",Workflows.Visibility.SHARED,null,List.of(),null)).get("id"));
        var folder = organisation.saveFolder(inaccessible,owner,null,new Organisation.Folder("Foreign",null,null));
        var tag = organisation.saveTag(inaccessible,owner,null,new Organisation.Tag("Foreign","#7C3AED"));
        var root = "/api/v1/workspaces/" + inaccessible;
        var ownRoot = "/api/v1/workspaces/" + own;
        var principal = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(member,UUID.randomUUID()),null,List.of()));

        for (var path : List.of("","/members","/invitations","/dashboard","/dashboard/preferences","/activity",
                "/workflows","/folders","/tags","/favourites","/logo","/workflows/" + workflow)) {
            mvc.perform(get(root + path)).andExpect(status().isUnauthorized());
            mvc.perform(get(root + path).with(principal)).andExpect(status().isNotFound());
        }
        mvc.perform(post(root + "/archive").with(principal)).andExpect(status().isNotFound());
        mvc.perform(post(root + "/restore").with(principal)).andExpect(status().isNotFound());
        mvc.perform(delete(ownRoot + "/folders/" + folder).with(principal)).andExpect(status().isNotFound());
        mvc.perform(delete(ownRoot + "/tags/" + tag).with(principal)).andExpect(status().isNotFound());
        mvc.perform(delete(ownRoot + "/members/" + owner).with(principal)).andExpect(status().isNotFound());
        mvc.perform(delete(ownRoot + "/workflows/" + workflow).param("version","0").with(principal))
                .andExpect(status().isNotFound());
        for (var action : List.of("duplicate","restore","publish","activate","deactivate")) {
            mvc.perform(post(ownRoot + "/workflows/" + workflow + "/" + action)
                    .param("version","0").with(principal)).andExpect(status().isNotFound());
        }
        mvc.perform(put(ownRoot + "/favourites/" + workflow).with(principal)).andExpect(status().isNotFound());
        mvc.perform(delete(ownRoot + "/favourites/" + workflow).with(principal)).andExpect(status().isNotFound());

        var png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"PNG",png);
        var file = new MockMultipartFile("image","logo.png","image/png",png.toByteArray());
        mvc.perform(multipart(root + "/logo").file(file).with(principal)).andExpect(status().isNotFound());
        mvc.perform(multipart(ownRoot + "/logo").file(file).with(principal)).andExpect(status().isNoContent());
        mvc.perform(get(ownRoot + "/logo").with(principal)).andExpect(status().isOk())
                .andExpect(content().contentType("image/png")).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(delete(ownRoot + "/logo").with(principal)).andExpect(status().isNoContent());
        mvc.perform(get(ownRoot + "/logo").with(principal)).andExpect(status().isNotFound());

        mvc.perform(put(ownRoot + "/dashboard/preferences").with(principal).contentType("application/json")
                .content("{\"widgets\":[\"activity\",\"inventory\"],\"timeZone\":\"Asia/Colombo\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(ownRoot + "/dashboard/preferences").with(principal)).andExpect(status().isOk())
                .andExpect(jsonPath("$.widgets[0]").value("activity"))
                .andExpect(jsonPath("$.timeZone").value("Asia/Colombo"));
        mvc.perform(get(ownRoot + "/dashboard").with(principal)).andExpect(status().isOk())
                .andExpect(jsonPath("$.workflows.total").value(0))
                .andExpect(jsonPath("$.executions.total").value(0))
                .andExpect(jsonPath("$.schedules").isEmpty());
    }

    @Test
    void savesBuilderDraftWithWorkspacePermissionsAndRevisionChecks() throws Exception {
        var editor = user();
        var viewer = user();
        var workspace = workspace(editor);
        var other = workspace(editor);
        var workflow = id(workflows.create(workspace,editor,
                input("Builder test",Workflows.Visibility.SHARED,null,List.of(),null)).get("id"));
        join(workspace,viewer,"VIEWER");
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(editor,UUID.randomUUID()),null,List.of()));
        var reader = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(viewer,UUID.randomUUID()),null,List.of()));
        var path = "/api/v1/workspaces/" + workspace + "/workflows/" + workflow;
        var definition = """
                {"schemaVersion":1,"nodes":[{"id":"start","type":"MANUAL_TRIGGER","label":"Start",
                  "position":{"x":0,"y":0},"config":{}}],"edges":[]}
                """;
        var body = "{\"revision\":0,\"definition\":" + definition + "}";
        mvc.perform(get(path + "/definition").with(reader))
                .andExpect(status().isOk()).andExpect(jsonPath("$.editable").value(false));
        mvc.perform(put(path + "/definition").with(reader).contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/workspaces/" + other + "/workflows/" + workflow + "/definition").with(author))
                .andExpect(status().isNotFound());
        mvc.perform(put(path + "/definition").with(author).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(put(path + "/definition").with(author).contentType("application/json").content(body))
                .andExpect(status().isConflict());
        mvc.perform(get(path + "/definition").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.definition.nodes[0].id").value("start"));
        mvc.perform(post(path + "/import").with(author).contentType("application/json")
                .content("{\"revision\":1,\"definition\":" + definition + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        mvc.perform(get(path + "/export").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes[0].label").value("Start"));
        var imported = mvc.perform(post(path + "/import-new").with(author).contentType("application/json").content(definition))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.snapshot.revision").value(1))
                .andReturn();
        var created = new com.fasterxml.jackson.databind.ObjectMapper().readTree(imported.getResponse().getContentAsString())
                .path("workflowId").asText();
        mvc.perform(get("/api/v1/workspaces/" + workspace + "/workflows/" + created + "/definition").with(reader))
                .andExpect(status().isNotFound());
    }

    private String token(UUID invite) {
        var token=tokens.create();
        db.update("UPDATE workspace_invitations SET token_hash=? WHERE id=?",tokens.hash(token),invite.toString());
        return token;
    }

    @Test
    void queuesOneManualRunAndEnforcesWorkspaceAndViewerPermissions() throws Exception {
        var owner = user();
        var viewer = user();
        var workspace = workspace(owner);
        var other = workspace(owner);
        join(workspace, viewer, "VIEWER");
        var workflow = id(workflows.create(workspace, owner,
                input("Manual run", Workflows.Visibility.SHARED, null, List.of(), null)).get("id"));
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
        var reader = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(viewer, UUID.randomUUID()), null, List.of()));
        var root = "/api/v1/workspaces/" + workspace;
        var path = root + "/workflows/" + workflow;
        mvc.perform(put(path + "/definition").with(author).contentType("application/json").content("""
                {"revision":0,"definition":{"schemaVersion":1,"nodes":[{"id":"start","type":"MANUAL_TRIGGER",
                  "label":"Start","position":{"x":0,"y":0},"config":{}}],"edges":[]}}
                """)).andExpect(status().isOk());
        mvc.perform(post(path + "/execute").with(reader)).andExpect(status().isForbidden());
        var queued = mvc.perform(post(path + "/execute").with(author).header("Idempotency-Key", "manual-run"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.revision").value(1)).andReturn();
        var run = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(queued.getResponse().getContentAsString()).path("id").asText();
        mvc.perform(post(path + "/execute").with(author).header("Idempotency-Key", "manual-run"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.id").value(run));
        mvc.perform(get(root + "/executions/" + run).with(reader)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/workspaces/" + other + "/executions/" + run).with(author))
                .andExpect(status().isNotFound());
        mvc.perform(post(root + "/executions/" + run + "/cancel").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        var next = mvc.perform(post(path + "/execute").with(author).contentType("application/json")
                .content("{\"input\":{\"password\":\"sample-value\",\"amount\":9}}"))
                .andExpect(status().isAccepted()).andReturn();
        var nextId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(next.getResponse().getContentAsString()).path("id").asText();
        executionWorker.runNext();
        mvc.perform(get(root + "/executions/" + nextId).with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCESS"));
        mvc.perform(get(root + "/executions/" + nextId + "/nodes").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].status").value("SUCCESS"));
        mvc.perform(get(root + "/executions/" + nextId + "/preview").param("field", "input").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.value.password").value("[Redacted]"))
                .andExpect(jsonPath("$.value.amount").value(9));
        mvc.perform(get(root + "/executions/" + nextId + "/preview").param("field", "input").with(reader))
                .andExpect(status().isForbidden());
        mvc.perform(get(root + "/executions/export").param("workflowId", workflow.toString()).with(author))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(nextId)));
        mvc.perform(get(root + "/executions/export").param("workflowId", workflow.toString()).with(reader))
                .andExpect(status().isForbidden());
        mvc.perform(get(root + "/executions/analytics").param("workflowId", workflow.toString()).with(reader))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totals.succeeded").value(1))
                .andExpect(jsonPath("$.totals.cancelled").value(1)).andExpect(jsonPath("$.totals.successRate").value(50.0))
                .andExpect(jsonPath("$.workflows[0].total").value(2));
        var today = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString();
        mvc.perform(get(root + "/executions").param("from", today).param("through", today)
                .param("status", "SUCCESS").with(reader))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(nextId));
        mvc.perform(get(root + "/executions/" + nextId + "/logs").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(root + "/executions/" + nextId + "/logs").with(reader))
                .andExpect(status().isForbidden());
    }

    private UUID workspace(UUID owner) {
        return id(spaces.create(owner,new Workspaces.Input("Acceptance workspace","",null,null)).get("id"));
    }

    @Test
    void pausesAtCheckpointAndResumesTheOriginalRevision() throws Exception {
        var owner = user();
        var workspace = workspace(owner);
        var workflow = id(workflows.create(workspace, owner,
                input("Checkpoint run", Workflows.Visibility.PRIVATE, null, List.of(), null)).get("id"));
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
        var root = "/api/v1/workspaces/" + workspace;
        var path = root + "/workflows/" + workflow;
        var graph = """
                {"schemaVersion":1,"nodes":[
                  {"id":"start","type":"MANUAL_TRIGGER","label":"Start","position":{"x":0,"y":0},"config":{}},
                  {"id":"uuid","type":"GENERATE_UUID","label":"Create identifier","position":{"x":100,"y":0},
                    "config":{"variableName":"record"}},
                  {"id":"log","type":"LOG_MESSAGE","label":"Record identifier","position":{"x":200,"y":0},
                    "config":{"message":"{{variables.record}}"}}
                ],"edges":[
                  {"id":"one","source":"start","sourceHandle":"output","target":"uuid","targetHandle":"input"},
                  {"id":"two","source":"uuid","sourceHandle":"output","target":"log","targetHandle":"input"}
                ]}
                """;
        mvc.perform(put(path + "/definition").with(author).contentType("application/json")
                .content("{\"revision\":0,\"definition\":" + graph + "}")).andExpect(status().isOk());
        var response = mvc.perform(post(path + "/execute").with(author))
                .andExpect(status().isAccepted()).andReturn();
        var run = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(response.getResponse().getContentAsString()).path("id").asText();
        var execution = root + "/executions/" + run;

        executionWorker.runNext();
        executionWorker.runNext();
        assertEquals(2, db.queryForObject(
                "SELECT checkpoint_version FROM execution_checkpoints WHERE execution_id=?", Integer.class, run));
        mvc.perform(post(execution + "/pause").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAUSE_REQUESTED"));
        executionWorker.runNext();
        mvc.perform(get(execution).with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAUSED"));
        executionWorker.runNext();
        mvc.perform(get(execution + "/nodes").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        mvc.perform(put(path + "/definition").with(author).contentType("application/json")
                .content("{\"revision\":1,\"definition\":" + graph.replace("Record identifier", "New draft name") + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        mvc.perform(post(execution + "/resume").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("QUEUED"));
        executionWorker.runNext();
        mvc.perform(get(execution).with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS")).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(get(execution + "/nodes").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[2].name").value("Record identifier"));
        mvc.perform(get(execution + "/snapshot").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.nodes[2].label").value("Record identifier"))
                .andExpect(jsonPath("$.nodes[2].config").doesNotExist());
        assertEquals(List.of("execution.queued", "execution.started", "node.succeeded", "node.succeeded",
                "execution.pause_requested", "execution.paused", "execution.resumed", "node.succeeded",
                "execution.succeeded"), db.queryForList("""
                SELECT event_type FROM execution_events WHERE execution_id=? ORDER BY event_sequence
                """, String.class, run));
        mvc.perform(post(execution + "/cancel").with(author)).andExpect(status().isConflict());

        var timeout = mvc.perform(post(path + "/execute").with(author))
                .andExpect(status().isAccepted()).andReturn();
        var timeoutId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(timeout.getResponse().getContentAsString()).path("id").asText();
        executionWorker.runNext();
        db.update("UPDATE executions SET started_at=DATEADD(minute,-10,SYSUTCDATETIME()) WHERE id=?", timeoutId);
        executionWorker.runNext();
        mvc.perform(get(root + "/executions/" + timeoutId).with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TIMED_OUT"));
        mvc.perform(get(root + "/dead-letters").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].executionId").value(timeoutId))
                .andExpect(jsonPath("$[0].resolutionStatus").value("OPEN"));
        var retried = mvc.perform(post(root + "/executions/" + timeoutId + "/retry").with(author))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.revision").value(2)).andReturn();
        var retryId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(retried.getResponse().getContentAsString()).path("id").asText();
        assertNotEquals(timeoutId, retryId);
        mvc.perform(post(root + "/executions/" + timeoutId + "/retry").with(author))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.id").value(retryId));
        mvc.perform(get(root + "/dead-letters").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].resolutionStatus").value("RETRIED"));
    }

    private UUID user() {
        var user=UUID.randomUUID();
        db.update("""
                INSERT INTO users(id,email,normalized_email,password_hash,display_name,status,email_verified_at)
                VALUES (?,?,?,'unused','Phase 2 acceptance','ACTIVE',SYSUTCDATETIME())
                """,user.toString(),email(user),email(user));
        return user;
    }

    private void join(UUID space,UUID user,String role) {
        db.update("INSERT INTO workspace_members(workspace_id,user_id,role) VALUES (?,?,?)",space.toString(),user.toString(),role);
    }

    @Test
    void savesEncryptedScriptVersionsAndRejectsCrossWorkspaceReads() throws Exception {
        var owner = user();
        var workspace = workspace(owner);
        var other = workspace(owner);
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
        var root = "/api/v1/workspaces/" + workspace + "/scripts";
        var created = mvc.perform(post(root).with(author).contentType("application/json").content("""
                {"name":"Order total","source":"function execute() return 1 end"}
                """)).andExpect(status().isCreated()).andExpect(jsonPath("$.version").value(1)).andReturn();
        var id = new com.fasterxml.jackson.databind.ObjectMapper().readTree(created.getResponse().getContentAsString())
                .path("id").asText();
        mvc.perform(put(root + "/" + id).with(author).contentType("application/json").content("""
                {"name":"Order total","source":"function execute() return 2 end","version":1}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        mvc.perform(get(root + "/" + id).param("version", "1").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("function execute() return 1 end"));
        mvc.perform(get(root + "/" + id + "/versions").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/api/v1/workspaces/" + other + "/scripts/" + id).with(author))
                .andExpect(status().isNotFound());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FLOWFORGE_EXECUTION_LUA_IMAGE", matches = ".+")
    void executesLuaThroughTheLeasedWorkflowWorker() throws Exception {
        var owner = user();
        var workspace = workspace(owner);
        var workflow = id(workflows.create(workspace, owner,
                input("Lua run", Workflows.Visibility.PRIVATE, null, List.of(), null)).get("id"));
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
        var root = "/api/v1/workspaces/" + workspace;
        var path = root + "/workflows/" + workflow;
        mvc.perform(put(path + "/definition").with(author).contentType("application/json").content("""
                {"revision":0,"definition":{"schemaVersion":1,"nodes":[
                  {"id":"start","type":"MANUAL_TRIGGER","label":"Start","position":{"x":0,"y":0},"config":{}},
                  {"id":"lua","type":"LUA_SCRIPT","label":"Double","position":{"x":0,"y":100},
                    "config":{"source":"function execute(input) return { total = input.amount * 2 } end"}}
                ],"edges":[{"id":"one","source":"start","sourceHandle":"output","target":"lua","targetHandle":"input"}]}}
                """)).andExpect(status().isOk());
        var response = mvc.perform(post(path + "/execute").with(author).contentType("application/json")
                .content("{\"input\":{\"amount\":4}}")).andExpect(status().isAccepted()).andReturn();
        var run = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(response.getResponse().getContentAsString()).path("id").asText();
        executionWorker.runNext();
        db.update("""
                UPDATE executions SET lease_token=?,lease_until=DATEADD(second,-2,SYSUTCDATETIME()) WHERE id=?
                """, UUID.randomUUID().toString(), run);
        db.update("""
                INSERT INTO execution_attempts(execution_id,step_index,attempt_number,status) VALUES (?,1,1,'RUNNING')
                """, run);
        executionWorker.runNext();
        mvc.perform(get(root + "/executions/" + run + "/preview").param("field", "output").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.value.lua.total").value(8));
        assertNull(db.queryForObject("SELECT lease_token FROM executions WHERE id=?", Object.class, run));
        assertEquals(List.of("INTERRUPTED", "SUCCESS"), db.queryForList("""
                SELECT status FROM execution_attempts WHERE execution_id=? AND step_index=1 ORDER BY attempt_number
                """, String.class, run));
    }

    @Test
    void executesChildLoopsAndParallelBranchesWithIndependentRunRecords() throws Exception {
        var owner = user();
        var workspace = workspace(owner);
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
        var child = id(workflows.create(workspace, owner,
                input("Child workflow", Workflows.Visibility.PRIVATE, null, List.of(), null)).get("id"));
        var parent = id(workflows.create(workspace, owner,
                input("Parent workflow", Workflows.Visibility.PRIVATE, null, List.of(), null)).get("id"));
        var root = "/api/v1/workspaces/" + workspace;
        var path = root + "/workflows/" + parent;
        var trigger = """
                {"id":"start","type":"MANUAL_TRIGGER","label":"Start","position":{"x":0,"y":0},"config":{}}
                """;
        mvc.perform(put(root + "/workflows/" + child + "/definition").with(author).contentType("application/json")
                .content("{\"revision\":0,\"definition\":{\"schemaVersion\":1,\"nodes\":[" + trigger + "],\"edges\":[]}}"))
                .andExpect(status().isOk());
        var graph = """
                {"revision":0,"definition":{"schemaVersion":1,"nodes":[%s,
                  {"id":"call","type":"EXECUTE_ANOTHER_WORKFLOW","label":"Call child","position":{"x":20,"y":0},
                    "config":{"workflowId":"%s","outputMappings":{"value":"{{input.start.value}}"}}},
                  {"id":"loop","type":"LOOP","label":"Repeat","position":{"x":40,"y":0},
                    "config":{"bodyWorkflowId":"%s","mode":"FIXED","count":2}},
                  {"id":"parallel","type":"PARALLEL","label":"Parallel","position":{"x":60,"y":0},
                    "config":{"failurePolicy":"CONTINUE","branches":[
                        {"name":"Left","workflowId":"%s","inputMappings":{"value":"a"}},
                        {"name":"Right","workflowId":"%s","inputMappings":{"value":"b"}}
                    ]}}
                ],"edges":[
                  {"id":"e1","source":"start","sourceHandle":"output","target":"call","targetHandle":"input"},
                  {"id":"e2","source":"call","sourceHandle":"output","target":"loop","targetHandle":"input"},
                  {"id":"e3","source":"loop","sourceHandle":"output","target":"parallel","targetHandle":"input"}
                ]}}
                """.formatted(trigger, child, child, child, child);
        mvc.perform(put(path + "/definition").with(author).contentType("application/json").content(graph))
                .andExpect(status().isOk());
        var response = mvc.perform(post(path + "/execute").with(author).contentType("application/json")
                .content("{\"input\":{\"value\":10}}")).andExpect(status().isAccepted()).andReturn();
        var id = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response.getResponse().getContentAsString())
                .path("id").asText();
        for (int poll = 0; poll < 18; poll++) executionWorker.runNext();
        mvc.perform(get(root + "/executions/" + id).with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCESS"));
        mvc.perform(get(root + "/executions/" + id + "/preview").param("field", "output").param("step", "2").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.value[1].start.loop.index").value(1));
        mvc.perform(get(root + "/executions/" + id + "/preview").param("field", "output").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.value.parallel.branches[0].output.start.value").value("a"))
                .andExpect(jsonPath("$.value.parallel.branches[1].output.start.value").value("b"));
        assertEquals(5, db.queryForObject("SELECT COUNT(*) FROM executions WHERE parent_execution_id=?", Integer.class, id));
        mvc.perform(get(root + "/executions/" + id + "/children").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5));
    }

    @Test
    void storesIntegrationSecretsAndDeduplicatesAuthenticatedWebhookReceipts() throws Exception {
        var owner = user();
        var outsider = user();
        var workspace = workspace(owner);
        var other = workspace(outsider);
        var workflow = id(workflows.create(workspace, owner,
                input("Integration webhook", Workflows.Visibility.PRIVATE, null, List.of(), null)).get("id"));
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
        var root = "/api/v1/workspaces/" + workspace;
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var secret = UUID.randomUUID().toString();
        var credential = mvc.perform(post(root + "/credentials").with(author).contentType("application/json").content("""
                {"name":"Inbound signing key","type":"WEBHOOK_SECRET","enabled":true,"secret":{"secret":"%s"}}
                """.formatted(secret))).andExpect(status().isCreated()).andExpect(jsonPath("$.secret").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        var credentialId = json.readTree(credential).path("id").asText();
        var stored = db.queryForObject("SELECT secret_ciphertext FROM integration_credentials WHERE id=?",
                byte[].class, credentialId);
        assertFalse(new String(stored, java.nio.charset.StandardCharsets.UTF_8).contains(secret));
        mvc.perform(get("/api/v1/workspaces/" + other + "/credentials").with(author)).andExpect(status().isNotFound());
        join(workspace, outsider, "DEVELOPER");
        var developer = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(outsider, UUID.randomUUID()), null, List.of()));
        var credentialPath = root + "/credentials/" + credentialId;
        mvc.perform(get(credentialPath).with(developer)).andExpect(status().isNotFound());
        mvc.perform(put(credentialPath + "/grants/" + outsider).with(author)).andExpect(status().isNoContent());
        mvc.perform(get(credentialPath).with(developer)).andExpect(status().isOk()).andExpect(jsonPath("$.secret").doesNotExist());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                credentialPath + "/grants/" + outsider).with(author)).andExpect(status().isNoContent());
        mvc.perform(get(credentialPath).with(developer)).andExpect(status().isNotFound());
        mvc.perform(put(root + "/workflows/" + workflow + "/definition").with(author).contentType("application/json")
                .content("""
                        {"revision":0,"definition":{"schemaVersion":1,"nodes":[
                          {"id":"start","type":"WEBHOOK_TRIGGER","label":"Webhook","position":{"x":0,"y":0},"config":{}}
                        ],"edges":[]}}
                        """)).andExpect(status().isOk());
        activate(workspace, owner, workflow);
        var webhook = mvc.perform(post(root + "/webhooks").with(author).contentType("application/json").content("""
                {"name":"Inbound orders","workflowId":"%s","method":"POST",
                 "authentication":"HMAC_SHA256","credentialId":"%s","enabled":true}
                """.formatted(workflow, credentialId))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        var hook = json.readTree(webhook);
        var key = hook.path("webhookKey").asText();
        var path = "/api/v1/hooks/" + key;
        var payload = "{\"order\":42}";
        var timestamp = Long.toString(java.time.Instant.now().getEpochSecond());
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"));
        var message = timestamp + "\n" + key + "\nPOST\norder-42\n" + payload;
        var signature = "sha256=" + java.util.HexFormat.of().formatHex(
                mac.doFinal(message.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        mvc.perform(post(path).contentType("application/json").content(payload).header("X-Event-ID", "order-43")
                .header("X-FlowForge-Timestamp", timestamp).header("X-FlowForge-Signature", signature))
                .andExpect(status().isUnauthorized());
        var accepted = mvc.perform(post(path).contentType("application/json").content(payload).header("X-Event-ID", "order-42")
                .header("X-FlowForge-Timestamp", timestamp).header("X-FlowForge-Signature", signature))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.duplicate").value(false))
                .andReturn().getResponse().getContentAsString();
        var run = json.readTree(accepted).path("executionId").asText();
        mvc.perform(post(path).contentType("application/json").content(payload).header("X-Event-ID", "order-42")
                .header("X-FlowForge-Timestamp", timestamp).header("X-FlowForge-Signature", signature))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.duplicate").value(true))
                .andExpect(jsonPath("$.executionId").value(run));
        executionWorker.runNext();
        mvc.perform(get(root + "/executions/" + run + "/preview").param("field", "output").with(author))
                .andExpect(status().isOk()).andExpect(jsonPath("$.value.start.body.order").value(42));
    }

    @Test
    void persistsAndEnqueuesAOneTimeSchedule() throws Exception {
        var owner = user();
        var workspace = workspace(owner);
        var workflow = id(workflows.create(workspace, owner,
                input("Scheduled workflow", Workflows.Visibility.PRIVATE, null, List.of(), null)).get("id"));
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
        var root = "/api/v1/workspaces/" + workspace;
        mvc.perform(put(root + "/workflows/" + workflow + "/definition").with(author).contentType("application/json")
                .content("""
                        {"revision":0,"definition":{"schemaVersion":1,"nodes":[
                          {"id":"start","type":"SCHEDULE_TRIGGER","label":"Schedule","position":{"x":0,"y":0},"config":{}}
                        ],"edges":[]}}
                        """)).andExpect(status().isOk());
        activate(workspace, owner, workflow);
        var scheduled = mvc.perform(post(root + "/schedules").with(author).contentType("application/json").content("""
                {"name":"One time","workflowId":"%s","enabled":true,
                 "timing":{"type":"ONCE","startsAt":"%s","timeZone":"Asia/Colombo"}}
                """.formatted(workflow, java.time.Instant.now().plusSeconds(300)))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        var id = new com.fasterxml.jackson.databind.ObjectMapper().readTree(scheduled).path("id").asText();
        db.update("UPDATE integration_schedules SET next_run_at=DATEADD(second,-1,SYSUTCDATETIME()),starts_at=DATEADD(second,-1,SYSUTCDATETIME()) WHERE id=?", id);
        schedules.poll();
        schedules.poll();
        mvc.perform(get(root + "/schedules/" + id + "/runs").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].status").value("QUEUED"));
        executionWorker.runNext();
        var missed = mvc.perform(post(root + "/schedules").with(author).contentType("application/json").content("""
                {"name":"Skip a missed occurrence","workflowId":"%s","enabled":true,"misfirePolicy":"SKIP",
                 "timing":{"type":"ONCE","startsAt":"%s","timeZone":"Asia/Colombo"}}
                """.formatted(workflow, java.time.Instant.now().plusSeconds(300)))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        var missedId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(missed).path("id").asText();
        db.update("""
                UPDATE integration_schedules SET next_run_at=DATEADD(minute,-2,SYSUTCDATETIME()),
                    starts_at=DATEADD(minute,-2,SYSUTCDATETIME()) WHERE id=?
                """, missedId);
        schedules.poll();
        mvc.perform(get(root + "/schedules/" + missedId + "/runs").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1)).andExpect(jsonPath("$[0].status").value("SKIPPED_MISFIRE"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "PHASE5_MAILPIT_SMTP_PORT", matches = "[0-9]+")
    void executesHttpAndEmailInOneWorkflowAndCreatesANotification() throws Exception {
        var api = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/orders", request -> {
            try (request) {
                var body = "{\"total\":14}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                request.getResponseHeaders().set("Content-Type", "application/json");
                request.sendResponseHeaders(200, body.length);
                request.getResponseBody().write(body);
            }
        });
        api.start();
        try {
            var owner = user();
            var workspace = workspace(owner);
            var workflow = id(workflows.create(workspace, owner,
                    input("HTTP and mail", Workflows.Visibility.PRIVATE, null, List.of(), null)).get("id"));
            var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                    new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
            var root = "/api/v1/workspaces/" + workspace;
            mvc.perform(put(root + "/notifications/preferences").with(author).contentType("application/json")
                    .content("{\"success\":true,\"failure\":true}")).andExpect(status().isOk());
            var path = root + "/workflows/" + workflow;
            mvc.perform(put(path + "/definition").with(author).contentType("application/json").content("""
                    {"revision":0,"definition":{"schemaVersion":1,"nodes":[
                      {"id":"start","label":"Start","type":"MANUAL_TRIGGER","position":{"x":0,"y":0},"config":{}},
                      {"id":"fetch","label":"Fetch orders","type":"HTTP_REQUEST","position":{"x":1,"y":0},
                        "config":{"method":"GET","url":"http://127.0.0.1:%s/orders"}},
                      {"id":"mail","label":"Send report","type":"SEND_EMAIL","position":{"x":2,"y":0},
                        "config":{"recipient":"%s","subject":"Order total {{input.body.total}}","body":"Report ready"}}
                    ],"edges":[
                      {"id":"a","source":"start","sourceHandle":"output","target":"fetch","targetHandle":"input"},
                      {"id":"b","source":"fetch","sourceHandle":"output","target":"mail","targetHandle":"input"}
                    ]}}
                    """.formatted(api.getAddress().getPort(), email(owner)))).andExpect(status().isOk());
            var response = mvc.perform(post(path + "/execute").with(author).contentType("application/json")
                    .content("{\"input\":{}}")).andExpect(status().isAccepted()).andReturn();
            var run = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readTree(response.getResponse().getContentAsString()).path("id").asText();
            for (int attempt = 0; attempt < 8; attempt++) {
                executionWorker.runNext();
                if ("SUCCESS".equals(db.queryForObject("SELECT status FROM executions WHERE id=?", String.class, run))) break;
            }
            mvc.perform(get(root + "/executions/" + run).with(author))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCESS"));
            mvc.perform(get(root + "/executions/" + run + "/preview").param("field", "output").param("step", "1").with(author))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.value.body.total").value(14));
            mvc.perform(get(root + "/executions/" + run + "/preview").param("field", "output").with(author))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.value.mail.status").value("ACCEPTED_BY_SMTP"));
            mvc.perform(get(root + "/email-deliveries").with(author)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].status").value("SUCCESS"));
            mvc.perform(get(root + "/notifications").with(author)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].executionId").value(org.hamcrest.Matchers.equalToIgnoringCase(run)));
        } finally {
            api.stop(0);
        }
    }

    @Test
    void createsIndependentTemplateDraftAndRestoresWorkflowHistory() throws Exception {
        var owner = user();
        var workspace = workspace(owner);
        var workflow = id(workflows.create(workspace, owner,
                input("Template source", Workflows.Visibility.PRIVATE, null, List.of(), null)).get("id"));
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
        var root = "/api/v1/workspaces/" + workspace;
        var definition = root + "/workflows/" + workflow + "/definition";
        var versions = root + "/workflows/" + workflow + "/versions";
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var graph = """
                {"schemaVersion":1,"nodes":[{"id":"trigger","type":"MANUAL_TRIGGER","label":"Start",
                  "position":{"x":0,"y":0},"config":{}}],"edges":[]}
                """;
        mvc.perform(put(definition).with(author).contentType("application/json")
                .content("{\"revision\":0,\"definition\":" + graph + "}")).andExpect(status().isOk());
        activate(workspace, owner, workflow);
        mvc.perform(get(versions).with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].currentPublication").value(1));
        mvc.perform(put(definition).with(author).contentType("application/json")
                .content("{\"revision\":3,\"definition\":" + graph.replace("Start","Updated") + "}")).andExpect(status().isOk());
        mvc.perform(post(versions).with(author).contentType("application/json")
                .content("{\"revision\":4,\"label\":\"Draft changes\",\"description\":\"Edited trigger\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        mvc.perform(post(versions + "/compare").with(author).contentType("application/json")
                .content("{\"before\":1,\"after\":2}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes.modified[0]").value("trigger"))
                .andExpect(jsonPath("$.beforeGraph.nodes[0].label").value("Start"))
                .andExpect(jsonPath("$.afterGraph.nodes[0].label").value("Updated"))
                .andExpect(jsonPath("$.afterGraph.nodes[0].config").doesNotExist());
        mvc.perform(post(versions + "/1/restore").with(author).contentType("application/json")
                .content("{\"revision\":4}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.definition.nodes[0].label").value("Start"));
        var created = mvc.perform(post(root + "/templates").with(author).contentType("application/json")
                .content("""
                        {"workflow":"%s","name":"Workflow starter","category":"Operations","description":"Reusable starter"}
                        """.formatted(workflow))).andExpect(status().isOk()).andReturn();
        var template = mapper.readTree(created.getResponse().getContentAsString()).path("id").asText();
        var installed = mvc.perform(post(root + "/templates/" + template + "/install").with(author)
                .contentType("application/json").content("{\"name\":\"Independent copy\"}"))
                .andExpect(status().isOk()).andReturn();
        var copy = mapper.readTree(installed.getResponse().getContentAsString()).path("workflowId").asText();
        assertNotEquals(workflow.toString(),copy);
        mvc.perform(get(root + "/workflows/" + copy).with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.active").value(false));
        var saved = mvc.perform(get(root + "/workflows/" + copy + "/definition").with(author))
                .andExpect(status().isOk()).andReturn();
        assertNotEquals("trigger", mapper.readTree(saved.getResponse().getContentAsString())
                .path("definition").path("nodes").get(0).path("id").asText());
        mvc.perform(get(root + "/templates").param("query","Workflow starter").with(author)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].installations").value(1));
    }

    @Test
    void exportsOnlyAuthorizedWorkspaceAuditMetadata() throws Exception {
        var owner = user();
        var viewer = user();
        var workspace = workspace(owner);
        join(workspace, viewer, "VIEWER");
        db.update("UPDATE users SET display_name=? WHERE id=?", "=Audit export actor", owner.toString());
        workflows.create(workspace, owner, input("Audit export fixture", Workflows.Visibility.PRIVATE, null, List.of(), null));
        var author = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(owner, UUID.randomUUID()), null, List.of()));
        var reader = authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AccountPrincipal(viewer, UUID.randomUUID()), null, List.of()));
        var path = "/api/v1/workspaces/" + workspace + "/audit/export";
        mvc.perform(get(path).with(reader)).andExpect(status().isForbidden());
        var result = mvc.perform(get(path).param("query", "=Audit export actor").with(author))
                .andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(result.contains("\"'=Audit export actor\""));
    }

    @Test
    void limitsPlatformSettingsAndRejectsNewExecutionsDuringMaintenance() throws Exception {
        var owner = user();
        var workspace = workspace(owner);
        var workflow = id(workflows.create(workspace, owner,
                input("Maintenance fixture", Workflows.Visibility.PRIVATE, null, List.of(), null)).get("id"));
        var principal = new AccountPrincipal(owner, UUID.randomUUID());
        var member = authentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        var admin = authentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("PLATFORM_USERS_MANAGE"))));
        var path = "/api/v1/admin/platform/execution-settings";
        mvc.perform(get(path).with(member)).andExpect(status().isForbidden());
        var current = executionSettings.current();
        try {
            mvc.perform(put(path).with(admin).contentType("application/json").content("""
                    {"maintenance":true,"workspaceQueueLimit":50,"revision":%s}
                    """.formatted(current.revision()))).andExpect(status().isOk()).andExpect(jsonPath("$.maintenance").value(true));
            var run = "/api/v1/workspaces/" + workspace + "/workflows/" + workflow + "/execute";
            mvc.perform(post(run).with(member).contentType("application/json").content("{\"input\":{}}"))
                    .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("MAINTENANCE_MODE"));
        } finally {
            executionSettings.update(owner, new com.flowforge.platform.ExecutionSettings.Settings(current.maintenance(),
                    current.workspaceQueueLimit(), executionSettings.current().revision()));
        }
    }

    @Test
    void queuesOnlyOneDailyBackup() {
        var fixtureDirectory = java.nio.file.Path.of("target").toAbsolutePath().normalize();
        var scheduledBackups = new com.flowforge.platform.DatabaseBackups(db, true, fixtureDirectory.toString(), true, 0);
        scheduledBackups.enqueueDaily();
        scheduledBackups.enqueueDaily();
        assertEquals(1, db.queryForObject("""
                SELECT COUNT(*) FROM platform_backups
                WHERE scheduled_date=CONVERT(date,SYSUTCDATETIME()) AND requested_by IS NULL AND status='QUEUED'
                """, Integer.class));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "PHASE6_BACKUP_FIXTURE", matches = "true")
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void verifiesSqlServerBackupOfTheIsolatedDatabase() throws Exception {
        var id = databaseBackups.request(user());
        String state = "QUEUED";
        for (int attempt=0; attempt<100; attempt++) {
            databaseBackups.poll();
            state = db.queryForObject("SELECT status FROM platform_backups WHERE id=?", String.class, id.toString());
            if (List.of("VERIFIED","FAILED").contains(state)) break;
            Thread.sleep(200);
        }
        assertEquals("VERIFIED", state);
    }

    private void activate(UUID workspace, UUID owner, UUID workflow) {
        var version = ((Number) workflows.get(workspace, owner, workflow).get("version")).longValue();
        workflows.lifecycle(workspace, owner, workflow, "publish", version);
        workflows.lifecycle(workspace, owner, workflow, "activate", version + 1);
    }

    private static Workflows.Input input(String name,Workflows.Visibility visibility,UUID folder,List<UUID> tags,Long version) {
        return new Workflows.Input(name,"","HR",visibility,folder,tags,version,null);
    }
    private static UUID id(Object value) { return UUID.fromString(value.toString()); }
    private static String email(UUID id) { return id + "@example.test"; }
    private static int code(org.junit.jupiter.api.function.Executable call) { return assertThrows(ApiFailure.class,call).status().value(); }
}
