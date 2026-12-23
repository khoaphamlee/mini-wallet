package com.khoaphamlee.wallet.auth.api;

import com.khoaphamlee.wallet.auth.application.PinService;
import com.khoaphamlee.wallet.auth.application.UserService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The current user's profile and PIN. The user id always comes from the token, never from the request. */
@RestController
@RequestMapping("/api/v1/users/me")
public class UserController {

    private final UserService userService;
    private final PinService pinService;

    public UserController(UserService userService, PinService pinService) {
        this.userService = userService;
        this.pinService = pinService;
    }

    @GetMapping
    public UserResponse me(@AuthenticationPrincipal Jwt accessToken) {
        return UserResponse.from(userService.getById(userId(accessToken)));
    }

    @PutMapping("/pin")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setPin(@Valid @RequestBody SetPinRequest request, @AuthenticationPrincipal Jwt accessToken) {
        pinService.change(userId(accessToken), request.currentPin(), request.newPin());
    }

    private static UUID userId(Jwt accessToken) {
        return UUID.fromString(accessToken.getSubject());
    }
}
