package com.flowforge.workspace;

import com.flowforge.security.AccountPrincipal;
import java.io.IOException;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/workspaces/{workspace}/logo")
public class WorkspaceLogoController {
    private final WorkspaceLogos logos;

    public WorkspaceLogoController(WorkspaceLogos logos) {
        this.logos = logos;
    }

    @GetMapping(produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> get(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(logos.content(workspace,account.userId()));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void upload(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace,
                       @RequestParam("image") MultipartFile image) throws IOException {
        logos.upload(workspace,account.userId(),image);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@AuthenticationPrincipal AccountPrincipal account, @PathVariable UUID workspace) {
        logos.remove(workspace,account.userId());
    }
}
