package com.modulith.workflow.ops;

import com.modulith.workflow.kafka.KafkaAdapter;
import com.modulith.workflow.kafka.KafkaTopicsProperties;
import com.modulith.workflow.kafka.SdwKafkaProducer;
import com.modulith.workflow.kafka.SdwResponseListener;
import com.modulith.workflow.platform.audit.ManualActionAuditService;
import com.modulith.workflow.platform.security.UserContext;
import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.RetryJob;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.repository.RetryJobRepository;
import com.modulith.workflow.workflows.orchestration.Workflow3SendStage;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DlqServiceTest {

    @Mock
    private KafkaAdapter kafkaAdapter;
    @Mock
    private SdwResponseListener sdwResponseListener;
    @Mock
    private SdwKafkaProducer sdwKafkaProducer;
    @Mock
    private TradeRecordRepository tradeRecordRepository;
    @Mock
    private FileReceiptRepository fileReceiptRepository;
    @Mock
    private Workflow3SendStage workflow3SendStage;
    @Mock
    private ManualActionAuditService auditService;
    @Mock
    private UserContext userContext;
    @Mock
    private RetryJobRepository retryJobRepository;
    @Mock
    private TransactionTemplate transactionTemplate;

    @Test
    void inspectReturnsValidatedViews() {
        KafkaTopicsProperties topics = new KafkaTopicsProperties();
        topics.setDlq("dlq");
        String body = "{\"origin\":\"murex\",\"payload\":{\"tradeId\":\"T1\",\"fileId\":10,\"correlationId\":\"T1\"}}";
        ConsumerRecord<String, String> record = new ConsumerRecord<>("dlq", 0, 5L, "key", body);
        DlqService service = new TestDlqService(
                new KafkaProperties(),
                topics,
                record,
                List.of(record),
                kafkaAdapter,
                sdwResponseListener,
                sdwKafkaProducer,
                tradeRecordRepository,
                fileReceiptRepository,
                workflow3SendStage,
                auditService,
                userContext,
                retryJobRepository,
                transactionTemplate
        );

        List<DlqMessageView> views = service.inspect("dlq", 10);

        assertThat(views).hasSize(1);
        assertThat(views.get(0).valid()).isTrue();
        assertThat(views.get(0).origin()).isEqualTo("murex");
    }

    @Test
    void redriveDryRunSkipsSideEffects() {
        KafkaTopicsProperties topics = new KafkaTopicsProperties();
        topics.setDlq("dlq");
        String body = "{\"origin\":\"murex\",\"payload\":{\"tradeId\":\"T1\",\"fileId\":10,\"correlationId\":\"T1\"}}";
        ConsumerRecord<String, String> record = new ConsumerRecord<>("dlq", 0, 5L, "key", body);
        DlqService service = new TestDlqService(
                new KafkaProperties(),
                topics,
                record,
                List.of(record),
                kafkaAdapter,
                sdwResponseListener,
                sdwKafkaProducer,
                tradeRecordRepository,
                fileReceiptRepository,
                workflow3SendStage,
                auditService,
                userContext,
                retryJobRepository,
                transactionTemplate
        );

        DlqRedriveResponse response = service.redrive("dlq", new DlqRedriveRequest(0, 5L, null, true, "dry-run"));

        assertThat(response.dryRun()).isTrue();
        verifyNoInteractions(workflow3SendStage);
        verifyNoInteractions(retryJobRepository);
        verifyNoInteractions(auditService);
    }

    @Test
    void redriveMurexDispatchesSend() {
        KafkaTopicsProperties topics = new KafkaTopicsProperties();
        topics.setDlq("dlq");
        String body = "{\"origin\":\"murex\",\"payload\":{\"tradeId\":\"T1\",\"fileId\":10,\"correlationId\":\"T1\"}}";
        ConsumerRecord<String, String> record = new ConsumerRecord<>("dlq", 0, 5L, "key", body);
        DlqService service = new TestDlqService(
                new KafkaProperties(),
                topics,
                record,
                List.of(record),
                kafkaAdapter,
                sdwResponseListener,
                sdwKafkaProducer,
                tradeRecordRepository,
                fileReceiptRepository,
                workflow3SendStage,
                auditService,
                userContext,
                retryJobRepository,
                transactionTemplate
        );
        when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            org.springframework.transaction.support.TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(null);
        });
        TradeRecord trade = TradeRecord.builder().tradeId("T1").status(TradeStatus.TYPE_READY).build();
        when(tradeRecordRepository.findByTradeId("T1")).thenReturn(Optional.of(trade));
        when(userContext.username()).thenReturn("ops");
        when(retryJobRepository.findByIdempotencyKey(any())).thenReturn(Optional.empty());
        when(retryJobRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        DlqRedriveResponse response = service.redrive("dlq", new DlqRedriveRequest(0, 5L, "id-key", false, "retry"));

        assertThat(response.dryRun()).isFalse();
        verify(workflow3SendStage).sendTrades(eq(10L), eq(List.of(trade)));
        ArgumentCaptor<RetryJob> captor = ArgumentCaptor.forClass(RetryJob.class);
        verify(retryJobRepository, atLeastOnce()).save(captor.capture());
        verify(auditService).record(eq("DLQ_REDRIVE"), any(), any(), any(), any(), any(), eq(true), any(), any(), any(), any());
    }

    static class TestDlqService extends DlqService {
        private final ConsumerRecord<String, String> record;
        private final List<ConsumerRecord<String, String>> tail;

        TestDlqService(KafkaProperties kafkaProperties,
                       KafkaTopicsProperties topicsProperties,
                       ConsumerRecord<String, String> record,
                       List<ConsumerRecord<String, String>> tail,
                       KafkaAdapter kafkaAdapter,
                       SdwResponseListener sdwResponseListener,
                       SdwKafkaProducer sdwKafkaProducer,
                       TradeRecordRepository tradeRecordRepository,
                       FileReceiptRepository fileReceiptRepository,
                       Workflow3SendStage workflow3SendStage,
                       ManualActionAuditService auditService,
                       UserContext userContext,
                       RetryJobRepository retryJobRepository,
                       TransactionTemplate transactionTemplate) {
            super(kafkaProperties, topicsProperties, kafkaAdapter, sdwResponseListener, sdwKafkaProducer,
                    tradeRecordRepository, fileReceiptRepository, workflow3SendStage,
                    auditService, userContext, retryJobRepository, transactionTemplate);
            this.record = record;
            this.tail = tail;
        }

        @Override
        protected List<ConsumerRecord<String, String>> fetchTail(String topic, int limit) {
            return tail;
        }

        @Override
        protected ConsumerRecord<String, String> fetchRecord(String topic, int partition, long offset) {
            return record;
        }
    }
}
