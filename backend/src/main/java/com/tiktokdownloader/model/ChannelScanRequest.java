package com.tiktokdownloader.model;

public class ChannelScanRequest {
    private String channelUrl;
    private int maxVideos = 30;
    private String cookiesText;

    public String getChannelUrl() { return channelUrl; }
    public void setChannelUrl(String channelUrl) { this.channelUrl = channelUrl; }

    public int getMaxVideos() { return maxVideos; }
    public void setMaxVideos(int maxVideos) { this.maxVideos = maxVideos; }

    public String getCookiesText() { return cookiesText; }
    public void setCookiesText(String cookiesText) { this.cookiesText = cookiesText; }
}
