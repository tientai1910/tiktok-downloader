package com.tiktokdownloader.model;

import java.time.Instant;

public class DownloadTask {
    private String id;
    private String batchId;
    private String url;
    private String videoId;
    private String title;
    private String uploader;
    private TaskStatus status;
    private double progress;
    private String statusDetail;
    private String codecBefore;
    private String codecAfter;
    private boolean convertedToH264;
    private String fileName;
    private String relativePath;
    private long fileSize;
    private String errorMessage;
    private Instant createdAt;
    private Instant updatedAt;

    public DownloadTask() {
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
        this.status = TaskStatus.QUEUED;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getBatchId() { return batchId; }
    public void setBatchId(String batchId) { this.batchId = batchId; }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public String getVideoId() { return videoId; }
    public void setVideoId(String videoId) { this.videoId = videoId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getUploader() { return uploader; }
    public void setUploader(String uploader) { this.uploader = uploader; }

    public TaskStatus getStatus() { return status; }
    public void setStatus(TaskStatus status) {
        this.status = status;
        this.updatedAt = Instant.now();
    }

    public double getProgress() { return progress; }
    public void setProgress(double progress) {
        this.progress = progress;
        this.updatedAt = Instant.now();
    }

    public String getStatusDetail() { return statusDetail; }
    public void setStatusDetail(String statusDetail) {
        this.statusDetail = statusDetail;
        this.updatedAt = Instant.now();
    }

    public String getCodecBefore() { return codecBefore; }
    public void setCodecBefore(String codecBefore) { this.codecBefore = codecBefore; }

    public String getCodecAfter() { return codecAfter; }
    public void setCodecAfter(String codecAfter) { this.codecAfter = codecAfter; }

    public boolean isConvertedToH264() { return convertedToH264; }
    public void setConvertedToH264(boolean convertedToH264) { this.convertedToH264 = convertedToH264; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public String getRelativePath() { return relativePath; }
    public void setRelativePath(String relativePath) { this.relativePath = relativePath; }

    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }

    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
