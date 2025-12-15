package com.modulith.workflow.e2e;

import org.junit.jupiter.api.Test;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.htmlunit.HtmlUnitDriver;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.LocalServerPort;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SeleniumSmokeTest {

    @LocalServerPort
    private int port;

    @Test
    void homePageLoads() {
        WebDriver driver = new HtmlUnitDriver(true);
        driver.get("http://localhost:" + port + "/");
        String source = driver.getPageSource();
        assertThat(source).contains("Modulith Workflow UI");
        driver.quit();
    }
}
