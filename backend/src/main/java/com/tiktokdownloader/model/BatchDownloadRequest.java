package com.tiktokdownloader.model;

import java.util.List;

public class BatchDownloadRequest {
    private List<String> urls;
    private boolean forceH264 = true;
    private boolean preferHd = false;
    private boolean skipExisting = false;
    private String cookiesText;
    private String subFolder;

    public List<String> getUrls() { return urls; }
    public void setUrls(List<String> urls) { this.urls = urls; }

    public boolean isForceH264() { return forceH264; }
    public void setForceH264(boolean forceH264) { this.forceH264 = forceH264; }

    public boolean isPreferHd() { return preferHd; }
    public void setPreferHd(boolean preferHd) { this.preferHd = preferHd; }

    public boolean isSkipExisting() { return skipExisting; }
    public void setSkipExisting(boolean skipExisting) { this.skipExisting = skipExisting; }

    public String getCookiesText() { return cookiesText; }
    public void setCookiesText(String cookiesText) { this.cookiesText = cookiesText; }

    public String getSubFolder() { return subFolder; }
    public void setSubFolder(String subFolder) { this.subFolder = subFolder; }
}
