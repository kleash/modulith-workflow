package com.modulith.workflow.workflows.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "workflow")
@Getter
@Setter
public class WorkflowProperties {

    private WorkflowConfig workflow1 = new WorkflowConfig();
    private WorkflowConfig workflow2 = new WorkflowConfig();
    private Workflow3Config workflow3 = new Workflow3Config();

    @Getter
    @Setter
    public static class WorkflowConfig {
        private String mode;
        private String pullCron;
        private String inboundPath;
        private String outboundPath;
        private String slaTime;
        private Remote remote = new Remote();
    }

    @Getter
    @Setter
    public static class Workflow3Config extends WorkflowConfig {
        private FideApi fideApi = new FideApi();
        private Integer ackTimeoutSeconds = 20;
        private Integer typeRequestTimeoutSeconds = 30;
        private Integer exportCutoffSeconds = 60;
        private Remote exportRemote = new Remote();
    }

    @Getter
    @Setter
    public static class Remote {
        private String host;
        private int port;
        private String user;
        private String password;
        private String path;
    }

    @Getter
    @Setter
    public static class FideApi {
        private String baseUrl;
    }
}
