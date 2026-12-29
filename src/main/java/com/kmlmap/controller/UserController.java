package com.kmlmap.controller;

import com.kmlmap.auth.AccountService;
import com.kmlmap.auth.CurrentUser;
import com.kmlmap.dto.account.ChangePasswordRequest;
import com.kmlmap.dto.account.DeleteAccountRequest;
import com.kmlmap.dto.account.MessageResponse;
import com.kmlmap.dto.account.PasswordConfirmation;
import com.kmlmap.dto.account.UpdateProfileRequest;
import com.kmlmap.dto.account.UserResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * The signed-in account (always "me": there is no way to name another account here).
 * <pre>
 * GET    /api/users/me                       profile
 * PUT    /api/users/me                       {"fullName", "email"?, "currentPassword"?}
 * DELETE /api/users/me/email-change          cancel a pending email change
 * POST   /api/users/me/profile-picture       multipart field "file" (PNG or JPEG, up to 5 MB)
 * GET    /api/users/me/profile-picture       the picture (PNG)
 * DELETE /api/users/me/profile-picture       remove it
 * PUT    /api/users/me/change-password       {"currentPassword", "newPassword", "confirmPassword"}
 * POST   /api/users/me/sign-out-others       {"currentPassword"} end every other session
 * DELETE /api/users/me                       {"currentPassword", "confirmation": "DELETE"}
 * </pre>
 */
@RestController
@RequestMapping("/api/users/me")
public class UserController {

    private final AccountService accounts;

    public UserController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping
    public ResponseEntity<UserResponse> profile() {
        return ok(accounts.profile(CurrentUser.id()));
    }

    @PutMapping
    public ResponseEntity<Map<String, Object>> update(@Valid @RequestBody UpdateProfileRequest request,
                                                      HttpServletRequest http, HttpServletResponse response) {
        AccountService.ProfileUpdate result = accounts.update(CurrentUser.require(), request, http, response);
        return ok(Map.of("user", result.user(), "message", result.message()));
    }

    @DeleteMapping("/email-change")
    public ResponseEntity<UserResponse> cancelEmailChange() {
        return ok(accounts.cancelEmailChange(CurrentUser.require()));
    }

    @PostMapping(path = "/profile-picture", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UserResponse> uploadPicture(@RequestPart("file") MultipartFile file) {
        return ok(accounts.setPicture(CurrentUser.require(), file));
    }

    @GetMapping("/profile-picture")
    public ResponseEntity<Resource> picture() {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noCache().cachePrivate())
                .body(new FileSystemResource(accounts.picture(CurrentUser.require())));
    }

    @DeleteMapping("/profile-picture")
    public ResponseEntity<UserResponse> removePicture() {
        return ok(accounts.removePicture(CurrentUser.require()));
    }

    @PutMapping("/change-password")
    public ResponseEntity<MessageResponse> changePassword(@Valid @RequestBody ChangePasswordRequest request,
                                                          HttpServletRequest http, HttpServletResponse response) {
        return ok(accounts.changePassword(CurrentUser.require(), request, http, response));
    }

    @PostMapping("/sign-out-others")
    public ResponseEntity<MessageResponse> signOutOthers(@Valid @RequestBody PasswordConfirmation request,
                                                         HttpServletRequest http, HttpServletResponse response) {
        return ok(accounts.signOutOtherSessions(CurrentUser.require(), request.currentPassword(), http, response));
    }

    @DeleteMapping
    public ResponseEntity<MessageResponse> delete(@Valid @RequestBody DeleteAccountRequest request,
                                                  HttpServletRequest http, HttpServletResponse response) {
        return ok(accounts.delete(CurrentUser.require(), request, http, response));
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
