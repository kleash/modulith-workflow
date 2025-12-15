package com.modulith.workflow.sftp;

import com.jcraft.jsch.ChannelSftp;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Vector;

public class SftpClient implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SftpClient.class);
    private final Session session;
    private final ChannelSftp channel;

    public SftpClient(String host, int port, String user, String password) {
        try {
            JSch jsch = new JSch();
            session = jsch.getSession(user, host, port);
            session.setPassword(password);
            Properties config = new Properties();
            config.put("StrictHostKeyChecking", "no");
            session.setConfig(config);
            session.connect(10000);
            channel = (ChannelSftp) session.openChannel("sftp");
            channel.connect(10000);
        } catch (JSchException e) {
            throw new IllegalStateException("Unable to connect to SFTP", e);
        }
    }

    public void downloadTo(Path localPath, String remotePath) {
        try {
            Files.createDirectories(localPath.getParent());
            try (FileOutputStream fos = new FileOutputStream(localPath.toFile())) {
                channel.get(remotePath, fos);
                log.info("Downloaded {} to {}", remotePath, localPath);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Unable to download " + remotePath, e);
        }
    }

    public void upload(Path localPath, String remotePath) {
        try {
            channel.put(localPath.toString(), remotePath);
            log.info("Uploaded {} to {}", localPath, remotePath);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to upload " + localPath, e);
        }
    }

    public Vector<ChannelSftp.LsEntry> list(String remoteDir) {
        try {
            return channel.ls(remoteDir);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to list remote dir " + remoteDir, e);
        }
    }

    @Override
    public void close() throws IOException {
        if (channel != null && channel.isConnected()) {
            channel.disconnect();
        }
        if (session != null && session.isConnected()) {
            session.disconnect();
        }
    }
}
