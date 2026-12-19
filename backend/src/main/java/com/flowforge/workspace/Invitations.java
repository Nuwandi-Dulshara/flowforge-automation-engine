package com.flowforge.workspace;

import com.flowforge.audit.SecurityMail;
import com.flowforge.common.ApiFailure;
import com.flowforge.security.OpaqueTokens;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.flowforge.workspace.Workspaces.*;

@Service
@Transactional
public class Invitations {
    public record Invite(@NotBlank @Email @Size(max = 254) String email, @NotNull Role role) {}
    public record Acceptance(@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token) {}

    private final Workspaces workspaces;
    private final JdbcTemplate db;
    private final OpaqueTokens tokens;
    private final SecurityMail mail;
    private final String publicUrl;
    private final int expiryMinutes;

    public Invitations(JdbcTemplate db, Workspaces workspaces, OpaqueTokens tokens, SecurityMail mail,
                       @Value("${APP_PUBLIC_URL:http://localhost:5173}") String publicUrl,
                       @Value("${FLOWFORGE_INVITE_EXPIRY_MINUTES:2880}") int expiryMinutes) {
        if (expiryMinutes < 1 || expiryMinutes > 10080) {
            throw new IllegalArgumentException("Invitation expiry must be between 1 and 10080 minutes.");
        }
        this.workspaces = workspaces;
        this.db = db;
        this.tokens = tokens;
        this.mail = mail;
        this.publicUrl = publicUrl.replaceFirst("/+$", "");
        this.expiryMinutes = expiryMinutes;
    }

    public List<Map<String, Object>> list(UUID workspace, UUID user) {
        workspaces.require(workspace, user, Role.ADMIN, false);
        return db.queryForList("""
                SELECT id,email_normalized AS email,role,CONVERT(varchar(33),expires_at,126) AS expiresAt,
                  CASE WHEN status='PENDING' AND expires_at<=SYSUTCDATETIME() THEN 'EXPIRED' ELSE status END AS status
                FROM workspace_invitations WHERE workspace_id=? ORDER BY created_at DESC,id
                """, workspace.toString());
    }

    public void create(UUID workspace, UUID user, Invite invite) {
        workspaces.require(workspace, user, Role.ADMIN, true);
        rate(workspace);
        var email = invite.email().strip().toLowerCase(Locale.ROOT);
        if (!db.queryForList("""
                SELECT 1 FROM workspace_members m JOIN users u ON u.id=m.user_id
                WHERE m.workspace_id=? AND u.normalized_email=?
                """, workspace.toString(), email).isEmpty()) throw conflict("This person is already a member.");
        db.update("""
                UPDATE workspace_invitations SET status='EXPIRED'
                WHERE workspace_id=? AND email_normalized=? AND status='PENDING' AND expires_at<=SYSUTCDATETIME()
                """, workspace.toString(), email);
        var token = tokens.create();
        var id = UUID.randomUUID();
        unique(() -> db.update("""
                INSERT INTO workspace_invitations(id,workspace_id,email_normalized,role,token_hash,status,expires_at,invited_by)
                VALUES (?,?,?,?,?,'PENDING',DATEADD(minute,?,SYSUTCDATETIME()),?)
                """, id.toString(), workspace.toString(), email, invite.role().name(), tokens.hash(token),
                expiryMinutes, user.toString()), "An invitation is already pending for this email.");
        send(email, token);
        workspaces.activity(workspace, user, "INVITATION_SENT", "invitation", id, null);
    }

    public void resend(UUID workspace, UUID user, UUID id) {
        workspaces.require(workspace, user, Role.ADMIN, true);
        rate(workspace);
        var invite = one(db.queryForList("""
                SELECT email_normalized FROM workspace_invitations
                WHERE workspace_id=? AND id=? AND status IN ('PENDING','EXPIRED')
                """, workspace.toString(), id.toString()));
        var token = tokens.create();
        unique(() -> db.update("""
                UPDATE workspace_invitations SET token_hash=?,status='PENDING',sent_at=SYSUTCDATETIME(),
                       expires_at=DATEADD(minute,?,SYSUTCDATETIME())
                WHERE workspace_id=? AND id=?
                """, tokens.hash(token), expiryMinutes, workspace.toString(), id.toString()),
                "A newer invitation is already pending for this email.");
        send(invite.get("email_normalized").toString(), token);
        workspaces.activity(workspace, user, "INVITATION_RESENT", "invitation", id, null);
    }

    public void revoke(UUID workspace, UUID user, UUID id) {
        workspaces.require(workspace, user, Role.ADMIN, true);
        if (db.update("""
                UPDATE workspace_invitations SET status='REVOKED'
                WHERE workspace_id=? AND id=? AND status='PENDING' AND expires_at>SYSUTCDATETIME()
                """, workspace.toString(), id.toString()) == 0) throw missing();
        workspaces.activity(workspace, user, "INVITATION_REVOKED", "invitation", id, null);
    }

    public UUID accept(UUID user, Acceptance request) {
        var hash = tokens.hash(request.token());
        var candidate = one(db.queryForList(
                "SELECT workspace_id FROM workspace_invitations WHERE token_hash=?", hash));
        var workspace = UUID.fromString(candidate.get("workspace_id").toString());
        workspaces.lock(workspace);
        var invite = one(db.queryForList("""
                SELECT i.id,i.role,w.archived_at FROM workspace_invitations i
                JOIN users u ON u.normalized_email=i.email_normalized AND u.email_verified_at IS NOT NULL AND u.status='ACTIVE'
                JOIN workspaces w ON w.id=i.workspace_id
                WHERE i.workspace_id=? AND i.token_hash=? AND i.status='PENDING'
                    AND i.expires_at>SYSUTCDATETIME() AND u.id=?
                """, workspace.toString(), hash, user.toString()));
        if (invite.get("archived_at") != null) throw conflict("This workspace is archived.");
        db.update("""
                INSERT INTO workspace_members(workspace_id,user_id,role)
                SELECT ?,?,? WHERE NOT EXISTS (SELECT 1 FROM workspace_members WHERE workspace_id=? AND user_id=?)
                """, workspace.toString(), user.toString(), invite.get("role"), workspace.toString(), user.toString());
        db.update("UPDATE workspace_invitations SET status='ACCEPTED',accepted_at=SYSUTCDATETIME() WHERE id=?",
                invite.get("id"));
        workspaces.activity(workspace, user, "INVITATION_ACCEPTED", "member", user, null);
        return workspace;
    }

    private void rate(UUID workspace) {
        int recent = db.queryForObject("""
                SELECT COUNT(*) FROM workspace_activity WHERE workspace_id=?
                  AND action IN ('INVITATION_SENT','INVITATION_RESENT') AND created_at>DATEADD(hour,-1,SYSUTCDATETIME())
                """, Integer.class, workspace.toString());
        if (recent >= 20) throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "INVITATION_RATE_LIMIT",
                "Too many invitations were sent. Try again in an hour.");
    }

    private void send(String email, String token) {
        mail.queue(email, "FlowForge workspace invitation",
                "Sign in with this verified email to accept your invitation.\n\n"
                        + publicUrl + "/app/invitations/accept#token=" + token, expiryMinutes);
    }
}
