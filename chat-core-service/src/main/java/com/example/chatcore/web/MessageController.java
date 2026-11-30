package com.example.chatcore.web;

import com.example.chatcore.dto.ChatDtos.MessageResponse;
import com.example.chatcore.dto.ChatDtos.SendMessageRequest;
import com.example.chatcore.service.MessageService;
import com.example.chatcore.service.MessageService.SendResult;
import com.example.common.JwtSupport;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/messages")
public class MessageController {

    private final MessageService messageService;

    public MessageController(MessageService messageService) {
        this.messageService = messageService;
    }

    /** Protocol A (HTTP/REST) send path. 201 = first acceptance, 200 = idempotent retry. */
    @PostMapping
    public ResponseEntity<MessageResponse> send(@AuthenticationPrincipal Jwt jwt,
                                                @Valid @RequestBody SendMessageRequest request) {
        SendResult result = messageService.send(JwtSupport.userId(jwt), request);
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.message());
    }
}
