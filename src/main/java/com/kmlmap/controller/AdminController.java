package com.kmlmap.controller;

import com.kmlmap.auth.AdminService;
import com.kmlmap.auth.CurrentUser;
import com.kmlmap.dto.account.AdminUserResponse;
import com.kmlmap.dto.account.StatusRequest;
import com.kmlmap.entity.User;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Administration, for accounts with the role ADMIN only (other accounts get 403):
 * <pre>
 * GET   /api/admin/users                 every account (no passwords, no files)
 * PATCH /api/admin/users/{id}/status     {"status": "ACTIVE" | "DISABLED"}
 * </pre>
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService admin;

    public AdminController(AdminService admin) {
        this.admin = admin;
    }

    @GetMapping("/users")
    public ResponseEntity<List<AdminUserResponse>> users() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(admin.list());
    }

    @PatchMapping("/users/{id}/status")
    public ResponseEntity<AdminUserResponse> setStatus(@PathVariable long id, @Valid @RequestBody StatusRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(admin.setStatus(CurrentUser.require(), id, User.Status.valueOf(request.status())));
    }
}
