package com.example.chatcore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.example.chatcore.client.IdentityClient;
import com.example.chatcore.dto.ChatDtos.HistoryResponse;
import com.example.chatcore.dto.ChatDtos.SendMessageRequest;
import com.example.chatcore.repository.MessageRepository;
import com.example.chatcore.service.ConversationService;
import com.example.chatcore.service.MessageService;
import com.example.chatcore.service.MessageService.SendResult;
import com.example.common.ApiException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Runs against the in-memory H2 database (default profile). No Docker needed. */
@SpringBootTest(properties = "chat.outbox.enabled=false")
class MessageServiceTest {

    @Autowired
    ConversationService conversationService;
    @Autowired
    MessageService messageService;
    @Autowired
    MessageRepository messageRepository;

    @MockitoBean
    IdentityClient identityClient;

    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();

    @BeforeEach
    void identityAlwaysSaysUserExists() {
        when(identityClient.userExists(any(), any())).thenReturn(true);
    }

    private UUID newPrivateConversation() {
        return conversationService.createPrivate(alice, bob, "token").conversation().id();
    }

    @Test
    void privateConversationIsCreatedOnlyOnce() {
        var first = conversationService.createPrivate(alice, bob, "token");
        var second = conversationService.createPrivate(bob, alice, "token"); // reversed order
        assertThat(first.created()).isTrue();
        assertThat(second.created()).isFalse();
        assertThat(second.conversation().id()).isEqualTo(first.conversation().id());
    }

    @Test
    void sequenceNumbersAreGaplessUnderConcurrentSends() throws Exception {
        UUID conversationId = newPrivateConversation();
        int threads = 20;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<SendResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            UUID sender = i % 2 == 0 ? alice : bob;
            int n = i;
            futures.add(pool.submit(() -> {
                start.await();
                return messageService.send(sender,
                        new SendMessageRequest(UUID.randomUUID(), conversationId, "message " + n));
            }));
        }
        start.countDown();

        List<Long> sequences = new ArrayList<>();
        for (Future<SendResult> f : futures) {
            sequences.add(f.get(30, TimeUnit.SECONDS).message().serverSequence());
        }
        pool.shutdownNow();

        sequences.sort(Comparator.naturalOrder());
        List<Long> expected = new ArrayList<>();
        for (long s = 1; s <= threads; s++) {
            expected.add(s);
        }
        assertThat(sequences).isEqualTo(expected);
        assertThat(messageRepository.countByConversationId(conversationId)).isEqualTo(threads);
    }

    @Test
    void retryingTheSameClientMessageIdStoresExactlyOneRow() throws Exception {
        UUID conversationId = newPrivateConversation();
        UUID clientMessageId = UUID.randomUUID();
        int threads = 10;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<SendResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return messageService.send(alice,
                        new SendMessageRequest(clientMessageId, conversationId, "hello"));
            }));
        }
        start.countDown();

        List<SendResult> results = new ArrayList<>();
        for (Future<SendResult> f : futures) {
            results.add(f.get(30, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertThat(messageRepository.countByConversationId(conversationId)).isEqualTo(1);
        assertThat(results.stream().filter(SendResult::created).count()).isEqualTo(1);
        assertThat(results.stream().map(r -> r.message().messageId()).distinct().count()).isEqualTo(1);
    }

    @Test
    void nonMemberCannotSendOrReadHistory() {
        UUID conversationId = newPrivateConversation();
        UUID mallory = UUID.randomUUID();

        assertThatThrownBy(() -> messageService.send(mallory,
                new SendMessageRequest(UUID.randomUUID(), conversationId, "let me in")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> messageService.history(mallory, conversationId, 0, 50))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void historyIsOrderedAndPagedByCursor() {
        UUID conversationId = newPrivateConversation();
        for (int i = 1; i <= 5; i++) {
            messageService.send(alice, new SendMessageRequest(UUID.randomUUID(), conversationId, "m" + i));
        }

        HistoryResponse page1 = messageService.history(bob, conversationId, 0, 2);
        assertThat(page1.messages()).hasSize(2);
        assertThat(page1.hasMore()).isTrue();
        assertThat(page1.messages().get(0).serverSequence()).isEqualTo(1);
        assertThat(page1.nextAfter()).isEqualTo(2);

        HistoryResponse rest = messageService.history(bob, conversationId, page1.nextAfter(), 50);
        assertThat(rest.messages()).extracting(m -> m.serverSequence()).containsExactly(3L, 4L, 5L);
        assertThat(rest.hasMore()).isFalse();
    }
}
