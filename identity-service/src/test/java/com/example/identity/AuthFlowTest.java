package com.example.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class AuthFlowTest {

    @Autowired
    MockMvc mvc;

    @Test
    void registerLoginAndFetchProfile() throws Exception {
        String username = "user_" + UUID.randomUUID().toString().substring(0, 8);
        String register = """
                {"username":"%s","email":"%s@example.com","password":"correct-horse-battery"}
                """.formatted(username, username);

        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(register))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value(username));

        // registering the same user again must be rejected
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(register))
                .andExpect(status().isConflict());

        // wrong password -> 401
        String wrong = """
                {"username":"%s","password":"not-the-password"}
                """.formatted(username);
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(wrong))
                .andExpect(status().isUnauthorized());

        // correct password -> token
        String good = """
                {"username":"%s","password":"correct-horse-battery"}
                """.formatted(username);
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(good))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.accessToken");

        mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(username));

        // no token -> 401
        mvc.perform(get("/api/users/me")).andExpect(status().isUnauthorized());
    }
}
