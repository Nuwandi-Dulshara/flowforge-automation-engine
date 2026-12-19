package com.flowforge.workspace;

import com.flowforge.common.ImageUploads;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.sql.Types;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import static com.flowforge.workspace.Workspaces.*;

@Service
@Transactional(rollbackFor = IOException.class)
public class WorkspaceLogos {
    private final Workspaces workspaces;
    private final JdbcTemplate db;

    public WorkspaceLogos(JdbcTemplate db, Workspaces workspaces) {
        this.workspaces = workspaces;
        this.db = db;
    }

    public byte[] content(UUID workspace, UUID user) {
        workspaces.get(workspace,user);
        var bytes = db.queryForObject("SELECT logo_png FROM workspaces WHERE id=?",
                byte[].class,workspace.toString());
        if (bytes==null) throw missing();
        return bytes;
    }

    public void upload(UUID workspace, UUID user, MultipartFile file) throws IOException {
        workspaces.require(workspace,user,Role.ADMIN,true);
        if (!"image/png".equals(file.getContentType()) && !"image/jpeg".equals(file.getContentType())) {
            throw invalid();
        }
        var image = ImageUploads.read(file, WorkspaceLogos::invalid);
        var bytes = new ByteArrayOutputStream();
        if (!ImageIO.write(image,"PNG",bytes)) throw new IOException("PNG encoder unavailable");
        save(workspace,user,bytes.toByteArray());
    }

    public void remove(UUID workspace, UUID user) {
        workspaces.require(workspace,user,Role.ADMIN,true);
        save(workspace,user,null);
    }

    private void save(UUID workspace, UUID user, byte[] png) {
        db.update("UPDATE workspaces SET logo_png=?,version=version+1,updated_at=SYSUTCDATETIME() WHERE id=?",
                new SqlParameterValue(Types.VARBINARY,png),workspace.toString());
        workspaces.activity(workspace,user,"WORKSPACE_LOGO_UPDATED","workspace",workspace,null);
    }

    private static com.flowforge.common.ApiFailure invalid() {
        return bad("Choose a PNG or JPEG image up to 2 MiB and 1024 × 1024 pixels.");
    }
}
