package com.flowforge.workspace;

import com.flowforge.common.ApiFailure;
import com.flowforge.dashboard.Dashboard;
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

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        var key = Base64.getEncoder().encodeToString(new byte[32]);
        registry.add("JWT_SIGNING_KEY", () -> key);
        registry.add("APP_ENCRYPTION_KEY", () -> key);
        registry.add("APP_PUBLIC_URL", () -> "http://localhost:5173");
        registry.add("FLOWFORGE_MAIL_POLL_MS", () -> "3600000");
        registry.add("spring.flyway.url", () -> System.getenv("TEST_DB_URL"));
        registry.add("spring.flyway.user", () -> System.getenv().getOrDefault("TEST_DB_USERNAME", ""));
        registry.add("spring.flyway.password", () -> System.getenv().getOrDefault("TEST_DB_PASSWORD", ""));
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
                .andExpect(jsonPath("$.executions").isEmpty())
                .andExpect(jsonPath("$.schedules").isEmpty());
    }

    private String token(UUID invite) {
        var token=tokens.create();
        db.update("UPDATE workspace_invitations SET token_hash=? WHERE id=?",tokens.hash(token),invite.toString());
        return token;
    }

    private UUID workspace(UUID owner) {
        return id(spaces.create(owner,new Workspaces.Input("Acceptance workspace","",null,null)).get("id"));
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

    private static Workflows.Input input(String name,Workflows.Visibility visibility,UUID folder,List<UUID> tags,Long version) {
        return new Workflows.Input(name,"","HR",visibility,folder,tags,version,null);
    }
    private static UUID id(Object value) { return UUID.fromString(value.toString()); }
    private static String email(UUID id) { return id + "@example.test"; }
    private static int code(org.junit.jupiter.api.function.Executable call) { return assertThrows(ApiFailure.class,call).status().value(); }
}
