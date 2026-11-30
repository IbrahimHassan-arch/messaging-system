package com.example.realtime.client;

import java.util.Map;
import java.util.UUID;

import com.example.realtime.dto.RealtimeDtos.SendPayload;
import com.example.realtime.dto.RealtimeDtos.StoredMessage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The gateway owns connections, not data. Every message is stored by Chat Core, and every
 * subscription is authorized by Chat Core; both calls carry the user's own JWT.
 */
@Component
public class ChatCoreClient {

    private static final Logger log = LoggerFactory.getLogger(ChatCoreClient.class);

    public enum Membership { MEMBER, NOT_MEMBER, NOT_FOUND, UNAVAILABLE }

    /** status is the HTTP status from Chat Core, or 503 when Chat Core could not be reached. */
    public record SendOutcome(int status, StoredMessage message, String error) {

        public boolean stored() {
            return status == 200 || status == 201;
        }

        public boolean duplicate() {
            return status == 200;
        }
    }

    private record SendBody(UUID clientMessageId, UUID conversationId, String content) {
    }

    private final RestClient restClient;

    public ChatCoreClient(@Value("${chat-core.base-url}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public SendOutcome send(String bearerToken, SendPayload payload) {
        try {
            return restClient.post()
                    .uri("/api/messages")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new SendBody(payload.clientMessageId(), payload.conversationId(), payload.content()))
                    .exchange((request, response) -> {
                        int code = response.getStatusCode().value();
                        if (code == 200 || code == 201) {
                            return new SendOutcome(code, response.bodyTo(StoredMessage.class), null);
                        }
                        return new SendOutcome(code, null, problemDetail(response.bodyTo(Map.class), code));
                    });
        } catch (RestClientException e) {
            log.warn("Chat Core send failed: {}", e.toString());
            return new SendOutcome(503, null, "Chat Core is unavailable");
        }
    }

    public Membership checkMembership(String bearerToken, UUID conversationId) {
        try {
            Integer code = restClient.get()
                    .uri("/api/conversations/{id}/membership", conversationId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken)
                    .exchange((request, response) -> response.getStatusCode().value());
            if (code == null) {
                return Membership.UNAVAILABLE;
            }
            return switch (code) {
                case 204, 200 -> Membership.MEMBER;
                case 403, 401 -> Membership.NOT_MEMBER;
                case 404 -> Membership.NOT_FOUND;
                default -> Membership.UNAVAILABLE;
            };
        } catch (RestClientException e) {
            log.warn("Chat Core membership check failed: {}", e.toString());
            return Membership.UNAVAILABLE;
        }
    }

    private static String problemDetail(Map<?, ?> body, int status) {
        if (body != null && body.get("detail") != null) {
            return String.valueOf(body.get("detail"));
        }
        return "Chat Core answered HTTP " + status;
    }
}
