package com.example.chatcore.web;

import java.util.List;
import java.util.UUID;

import com.example.chatcore.dto.ChatDtos.ConversationResponse;
import com.example.chatcore.dto.ChatDtos.GroupConversationRequest;
import com.example.chatcore.dto.ChatDtos.HistoryResponse;
import com.example.chatcore.dto.ChatDtos.PrivateConversationRequest;
import com.example.chatcore.service.ConversationService;
import com.example.chatcore.service.ConversationService.ConversationResult;
import com.example.chatcore.service.MembershipService;
import com.example.chatcore.service.MessageService;
import com.example.common.JwtSupport;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

    private final ConversationService conversationService;
    private final MessageService messageService;
    private final MembershipService membershipService;

    public ConversationController(ConversationService conversationService, MessageService messageService,
                                  MembershipService membershipService) {
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.membershipService = membershipService;
    }

    /** 201 when created, 200 when the private conversation already existed. */
    @PostMapping("/private")
    public ResponseEntity<ConversationResponse> createPrivate(@AuthenticationPrincipal Jwt jwt,
                                                              @Valid @RequestBody PrivateConversationRequest request) {
        ConversationResult result = conversationService.createPrivate(
                JwtSupport.userId(jwt), request.targetUserId(), jwt.getTokenValue());
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.conversation());
    }

    @PostMapping("/group")
    public ResponseEntity<ConversationResponse> createGroup(@AuthenticationPrincipal Jwt jwt,
                                                            @Valid @RequestBody GroupConversationRequest request) {
        ConversationResponse created = conversationService.createGroup(
                JwtSupport.userId(jwt), request.name(), request.memberIds(), jwt.getTokenValue());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping
    public List<ConversationResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return conversationService.listFor(JwtSupport.userId(jwt));
    }

    /** History and offline sync: pass the last serverSequence you have as ?after= . */
    @GetMapping("/{id}/messages")
    public HistoryResponse history(@AuthenticationPrincipal Jwt jwt,
                                   @PathVariable UUID id,
                                   @RequestParam(defaultValue = "0") long after,
                                   @RequestParam(defaultValue = "50") int limit) {
        return messageService.history(JwtSupport.userId(jwt), id, after, limit);
    }

    /**
     * 204 if the caller is an active participant, otherwise 403/404. The real-time gateway calls this
     * (with the user's own JWT) before it allows a STOMP subscription to the conversation.
     */
    @GetMapping("/{id}/membership")
    public ResponseEntity<Void> membership(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        membershipService.requireActiveMember(id, JwtSupport.userId(jwt));
        return ResponseEntity.noContent().build();
    }
}
