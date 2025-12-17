# Activiti Removal – Stage-Based Plans (Workflow-Specific, No Shared Engine)

Principles:
- Remove Activiti entirely; each workflow is orchestrated by its own code (stages as methods/classes).
- Keep workflows isolated: no shared job repo or common orchestration layer.
- Use existing persistence (`FileReceipt`, `TradeRecord`) for state/idempotency; leverage Spring Scheduling and Retry where needed.
- Favor idempotent stages so multiple app instances can run safely (duplicates are ignored by checksum/status).

## Workflow1 (SDW → Transform → Fide SFTP)
Stages (classes or methods):
1) `W1StagePoll`: poll SFTP for inbound file. If no file by 08:00 local, raise CRITICAL alert (`AlertService`). Continue polling after SLA.
2) `W1StageStore`: download + store to S3/MinIO via `StorageService`; set `FileReceipt` to STORED.
3) `W1StageTransform`: reuse `Workflow1Service.transform`; set status TRANSFORMED.
4) `W1StageSend`: reuse `Workflow1Service.sendToFide`; set status SENT/COMPLETED.

Orchestrator (`W1OrchestratorStages`), invoked by `@Scheduled` poll (e.g., every 2–5 min):
```java
public void runOnce() {
  Optional<Path> fileOpt = w1StagePoll.poll();
  if (fileOpt.isEmpty()) return;
  Path file = fileOpt.get();

  FileReceipt receipt = ingestionService.ingestWorkflow1(file); // idempotent by checksum

  if (!FileStatus.STORED.equals(receipt.getStatus())) {
    String key = w1StageStore.store(file);
    receipt.setS3Key(key);
    receipt.setStatus(FileStatus.STORED);
    repo.save(receipt);
  }

  if (!FileStatus.TRANSFORMED.equals(receipt.getStatus())) {
    Path transformed = w1StageTransform.transform(file);
    receipt.setStatus(FileStatus.TRANSFORMED);
    repo.save(receipt);
    file = transformed;
  }

  if (!FileStatus.SENT.equals(receipt.getStatus())) {
    retryTemplate.execute(ctx -> { w1StageSend.send(file); return null; });
    receipt.setStatus(FileStatus.SENT);
    repo.save(receipt);
  }
}
```

Notes:
- SLA alert lives in `W1StagePoll`: if `now > 08:00` and no file seen today, create alert.
- Horizontal safety: checksum uniqueness + status checks prevent duplicate processing even if multiple instances poll.
- Retries: Spring Retry around send/transform/store; cap attempts and alert on exhaust.

## Workflow2 (MX Trade Types)
Stages:
1) `W2StagePoll`: pull/detect SFTP file (or push folder). Optional SLA check if needed.
2) `W2StageStore`: archive raw to S3; set STORED.
3) `W2StageParse`: wrap `Workflow2Service.parseAndUpsert`; set PARSED with processed/failed counts, alerts on partial/fail.

Orchestrator (`W2OrchestratorStages`), called from poller:
```java
public void runOnce() {
  Optional<Path> fileOpt = w2StagePoll.poll();
  if (fileOpt.isEmpty()) return;
  Path file = fileOpt.get();

  FileReceipt receipt = ingestionService.ingestWorkflow2(file); // idempotent

  if (!FileStatus.STORED.equals(receipt.getStatus())) {
    String key = w2StageStore.store(file);
    receipt.setS3Key(key);
    receipt.setStatus(FileStatus.STORED);
    repo.save(receipt);
  }

  if (!FileStatus.PARSED.equals(receipt.getStatus())) {
    retryTemplate.execute(ctx -> { w2StageParse.parseAndUpsert(receipt.getId(), file.toString()); return null; });
    // parseAndUpsert updates receipt with counts/status/alerts
  }
}
```

Notes:
- Idempotency via checksum and status guard inside parse stage.
- Horizontal safety: duplicate pulls ignored; no shared job queue.
- Retries around parse/upsert; alert on failure or partial already in `Workflow2Service`.

## Workflow3 (Fide Trades → SDW Enrich → Kafka → MX Acks → Fide Ack)
Stages:
1) `W3StagePoll`: pull/detect Fide SFTP file.
2) `W3StageStore`: archive raw to S3; set STORED.
3) `W3StageParseEnrich`: parse trades; request missing types from SDW; upsert types; create `TradeRecord`s; set ACK_PENDING and processed counts.
4) `W3StageSendMx`: send each trade to Kafka via `KafkaAdapter.sendTrade`; mark trades SENT.
5) `W3StageWaitAcks`: handled by Kafka listener + timeout scheduler:
   - Kafka listener accepts single or batch acks; for each correlationId (`tradeId`), call `tradeService.handleAck`.
   - After processing a batch, if all trades for the file are ACKED, trigger Stage 6.
   - A scheduled timeout (e.g., fixed-delay task scanning `ACK_PENDING` older than `ack-timeout-seconds`) raises alert and can mark remaining trades FAILED.
6) `W3StageAckFide`: aggregate acks and call Fide API (`Workflow3Service.sendAckToFide`); set FileReceipt to ACKED/COMPLETED.

Orchestrator (`W3OrchestratorStages`), invoked by poller:
```java
public void runOnce() {
  Optional<Path> fileOpt = w3StagePoll.poll();
  if (fileOpt.isEmpty()) return;
  Path file = fileOpt.get();

  FileReceipt receipt = ingestionService.ingestWorkflow3(file); // idempotent

  w3StageStore.store(receipt, file);

  w3StageParseEnrich.process(receipt.getId(), file.toString()); // sets ACK_PENDING, recordsProcessed

  w3StageSendMx.sendTrades(receipt.getId()); // mark trades SENT
}

// Kafka listener (batch-capable)
@KafkaListener(topics = "#{@topics.acks}")
public void onAck(String payload) {
  List<AckMessage> acks = parsePayload(payload); // handle array or single
  Set<Long> fileIds = new HashSet<>();
  for (AckMessage ack : acks) {
    TradeRecord rec = tradeService.handleAck(ack.correlationId(), ack.status(), ack.message());
    fileIds.add(rec.getFileReceipt().getId());
  }
  fileIds.forEach(this::tryFinalize);
}

private void tryFinalize(Long fileId) {
  FileReceipt r = fileRepo.findById(fileId).orElseThrow();
  long acked = tradeRepo.countByFileIdAndStatus(fileId, TradeStatus.ACKED);
  if (acked == Optional.ofNullable(r.getRecordsProcessed()).orElse(0)) {
    Map<String,Object> payload = ackBuilder.build(r); // aggregated ackPayload
    w3StageAckFide.ack(r.getId(), payload);
  }
}
```

Timeout handling (no job repo):
- `@Scheduled` task scans `FileReceipt` with status `ACK_PENDING` where `receivedAt` (or SENT timestamp) is older than `ack-timeout-seconds`; emits WARNING alert and optionally marks remaining trades FAILED.
- Late acks can still flip trade status if allowed; gate via flag.

Notes:
- Idempotency: checksum on ingest; status checks per stage; `TradeRecord` unique on tradeId.
- Horizontal safety: multiple instances can poll/send/listen; completion check is DB-based.
- Retries: Spring Retry for SDW calls, Kafka send, and Fide API; alert on exhaust.
