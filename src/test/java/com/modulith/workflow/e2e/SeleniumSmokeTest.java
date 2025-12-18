package com.modulith.workflow.e2e;

import com.modulith.workflow.trade.domain.TradeRecord;
import com.modulith.workflow.trade.domain.TradeStatus;
import com.modulith.workflow.trade.repository.TradeRecordRepository;
import com.modulith.workflow.workflows.domain.FileReceipt;
import com.modulith.workflow.workflows.domain.FileStatus;
import com.modulith.workflow.workflows.repository.FileReceiptRepository;
import com.modulith.workflow.workflows.service.WorkflowIngestionService;
import com.modulith.workflow.platform.audit.ManualActionAuditRepository;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.htmlunit.HtmlUnitDriver;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SeleniumSmokeTest {

    @LocalServerPort
    private int port;

    @Autowired
    private WorkflowIngestionService ingestionService;

    @Autowired
    private FileReceiptRepository fileReceiptRepository;

    @Autowired
    private TradeRecordRepository tradeRecordRepository;

    @Autowired
    private ManualActionAuditRepository manualActionAuditRepository;

    @Test
    void opsUiDrivesRecoveryFlows() throws Exception {
        String unique = Long.toString(Instant.now().toEpochMilli());
        Path w2File = Files.createTempFile("e2e-w2", ".csv");
        Files.writeString(w2File, "EQ,Equity-" + unique + "\nFUT,Future-" + unique);
        FileReceipt w2Receipt = ingestionService.ingestWorkflow2(w2File);

        String ackCorrelation = "E2E-ACK-" + unique;
        FileReceipt w3Receipt = fileReceiptRepository.save(FileReceipt.builder()
                .workflow("workflow3")
                .fileName("e2e-w3.csv")
                .status(FileStatus.AWAITING_ACKS)
                .recordsProcessed(2)
                .recordsFailed(0)
                .receivedAt(Instant.now())
                .correlationId("corr-e2e")
                .build());
        tradeRecordRepository.save(TradeRecord.builder()
                .tradeId(ackCorrelation)
                .mxCorrelationId(ackCorrelation)
                .status(TradeStatus.SENT_MUREX)
                .typeCode("EQ")
                .fileReceipt(w3Receipt)
                .sentAt(Instant.now())
                .build());

        WebDriver driver = new HtmlUnitDriver(true);
        try {
            driver.get("http://localhost:" + port + "/");
            WebDriverWait wait = new WebDriverWait(driver, Duration.ofSeconds(20));
            wait.until(ExpectedConditions.visibilityOfElementLocated(By.cssSelector("[data-testid='ops-file-id']")));

            JavascriptExecutor js = (JavascriptExecutor) driver;
            js.executeScript("document.querySelector('[data-testid=\"ops-file-id\"]').value = arguments[0];", w2Receipt.getId());
            js.executeScript("document.querySelector('[data-testid=\"ops-reason\"]').value = 'e2e';");
            js.executeScript("document.querySelector('[data-testid=\"ops-dry-run\"]').checked = false;");

            driver.findElement(By.cssSelector("[data-testid='w2-retry-parse']")).click();
            wait.until(ExpectedConditions.textToBePresentInElementLocated(
                    By.cssSelector("[data-testid='ops-feed']"), "W2 retry parse"));

            driver.findElement(By.cssSelector("[data-testid='ops-load-file']")).click();
            wait.until(ExpectedConditions.textToBePresentInElementLocated(
                    By.cssSelector("[data-testid='ops-state-panel']"), "workflow2"));

            js.executeScript("document.querySelector('[data-testid=\"w2-repair-reason\"]').value = 'repair';");
            js.executeScript("document.querySelector('[data-testid=\"w2-repair-dry-run\"]').checked = false;");
            driver.findElement(By.cssSelector("[data-testid='w2-repair-submit']")).click();
            wait.until(ExpectedConditions.textToBePresentInElementLocated(
                    By.cssSelector("[data-testid='ops-feed']"), "W2 repair types"));

            js.executeScript("document.querySelector('[data-testid=\"w3-ack-correlation\"]').value = arguments[0];", ackCorrelation);
            js.executeScript("document.querySelector('[data-testid=\"w3-ack-reason\"]').value = 'manual-ack';");
            driver.findElement(By.cssSelector("[data-testid='w3-manual-ack']")).click();
            wait.until(ExpectedConditions.textToBePresentInElementLocated(
                    By.cssSelector("[data-testid='ops-feed']"), "Manual ACK"));

            js.executeScript("document.querySelector('[data-testid=\"artifact-workflow\"]').value = 'workflow2';");
            js.executeScript("document.querySelector('[data-testid=\"artifact-file-id\"]').value = arguments[0];", w2Receipt.getId());
            driver.findElement(By.cssSelector("[data-testid='artifact-list']")).click();
            wait.until(ExpectedConditions.textToBePresentInElementLocated(By.id("artifact-status"), "Loaded"));

            driver.findElement(By.cssSelector("[data-testid='artifact-download']")).click();
            wait.until(d -> !manualActionAuditRepository.search(w2Receipt.getId(), "ARTIFACT_DOWNLOADED", null).isEmpty());
            assertThat(manualActionAuditRepository.search(w2Receipt.getId(), "ARTIFACT_DOWNLOADED", null)).isNotEmpty();

            js.executeScript("document.querySelector('[data-testid=\"audit-action\"]').value = 'W2_RETRY_PARSE';");
            driver.findElement(By.cssSelector("[data-testid='audit-search']")).click();
            wait.until(ExpectedConditions.numberOfElementsToBeMoreThan(By.cssSelector("#audit-list li"), 0));

            String pageSource = driver.getPageSource();
            assertThat(pageSource).contains("Workflow Health + Recovery Ops");
        } finally {
            driver.quit();
        }
    }
}
