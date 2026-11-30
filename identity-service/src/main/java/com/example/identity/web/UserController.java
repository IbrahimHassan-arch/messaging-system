package com.example.identity.web;

import java.util.List;
import java.util.UUID;

import com.example.common.JwtSupport;
import com.example.identity.dto.AuthDtos.PublicUserResponse;
import com.example.identity.dto.AuthDtos.UserResponse;
import com.example.identity.service.AuthService;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
public class UserController {

    private final AuthService authService;

    public UserController(AuthService authService) {
        this.authService = authService;
    }

    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return authService.me(JwtSupport.userId(jwt));
    }

    @GetMapping("/search")
    public List<PublicUserResponse> search(@RequestParam("q") String query) {
        return authService.search(query);
    }

    /** Also used by Chat Core to verify that a user exists before adding them to a conversation. */
    @GetMapping("/{id}")
    public PublicUserResponse byId(@PathVariable UUID id) {
        return authService.publicProfile(id);
    }
}
