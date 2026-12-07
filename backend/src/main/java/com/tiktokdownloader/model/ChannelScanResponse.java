package com.tiktokdownloader.model;

import java.util.List;

public class ChannelScanResponse {
    private String channelUrl;
    private String uploader;
    private int totalFound;
    private List<ChannelVideoItem> videos;

    public String getChannelUrl() { return channelUrl; }
    public void setChannelUrl(String channelUrl) { this.channelUrl = channelUrl; }

    public String getUploader() { return uploader; }
    public void setUploader(String uploader) { this.uploader = uploader; }

    public int getTotalFound() { return totalFound; }
    public void setTotalFound(int totalFound) { this.totalFound = totalFound; }

    public List<ChannelVideoItem> getVideos() { return videos; }
    public void setVideos(List<ChannelVideoItem> videos) { this.videos = videos; }
}
