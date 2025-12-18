package com.modulith.workflow.workflows.ops;

public record RemoteOverride(String host,
                             Integer port,
                             String user,
                             String password,
                             String path) {
}
