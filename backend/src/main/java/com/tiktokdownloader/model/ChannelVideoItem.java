package com.tiktokdownloader.model;

public class ChannelVideoItem {
    private String id;
    private String url;
    private String title;
    private String uploader;
    private Double duration;
    private Long viewCount;
    private String thumbnail;
    private boolean alreadyDownloaded;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getUploader() { return uploader; }
    public void setUploader(String uploader) { this.uploader = uploader; }

    public Double getDuration() { return duration; }
    public void setDuration(Double duration) { this.duration = duration; }

    public Long getViewCount() { return viewCount; }
    public void setViewCount(Long viewCount) { this.viewCount = viewCount; }

    public String getThumbnail() { return thumbnail; }
    public void setThumbnail(String thumbnail) { this.thumbnail = thumbnail; }

    public boolean isAlreadyDownloaded() { return alreadyDownloaded; }
    public void setAlreadyDownloaded(boolean alreadyDownloaded) { this.alreadyDownloaded = alreadyDownloaded; }
}
