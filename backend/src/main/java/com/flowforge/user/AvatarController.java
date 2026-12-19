package com.flowforge.user;

import com.flowforge.security.AccountPrincipal;
import java.io.IOException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/users/me/avatar")
public class AvatarController {
    private final AvatarService avatars;

    public AvatarController(AvatarService avatars) {
        this.avatars = avatars;
    }

    @GetMapping(produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> image(@AuthenticationPrincipal AccountPrincipal user) throws IOException {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
                .body(avatars.content(user.userId()));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<Void> upload(@AuthenticationPrincipal AccountPrincipal user, @RequestPart("file") MultipartFile file)
            throws IOException {
        avatars.upload(user.userId(), file);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping
    ResponseEntity<Void> remove(@AuthenticationPrincipal AccountPrincipal user) {
        avatars.remove(user.userId());
        return ResponseEntity.noContent().build();
    }
}
