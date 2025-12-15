package com.modulith.workflow.sdw;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "sdw")
@Getter
@Setter
public class SdwProperties {

    /**
     * Base URL for the SDW mock/service (e.g. http://localhost:8088).
     */
    private String baseUrl = "http://localhost:8088";
}
