package com.tiktokdownloader.model;

public class ToolStatusResponse {
    private String ytDlpVersion;
    private boolean ytDlpAvailable;
    private boolean ffmpegAvailable;
    private boolean ffprobeAvailable;
    private String downloadDir;
    private int activeTasks;
    private int totalTasks;

    public String getYtDlpVersion() { return ytDlpVersion; }
    public void setYtDlpVersion(String ytDlpVersion) { this.ytDlpVersion = ytDlpVersion; }

    public boolean isYtDlpAvailable() { return ytDlpAvailable; }
    public void setYtDlpAvailable(boolean ytDlpAvailable) { this.ytDlpAvailable = ytDlpAvailable; }

    public boolean isFfmpegAvailable() { return ffmpegAvailable; }
    public void setFfmpegAvailable(boolean ffmpegAvailable) { this.ffmpegAvailable = ffmpegAvailable; }

    public boolean isFfprobeAvailable() { return ffprobeAvailable; }
    public void setFfprobeAvailable(boolean ffprobeAvailable) { this.ffprobeAvailable = ffprobeAvailable; }

    public String getDownloadDir() { return downloadDir; }
    public void setDownloadDir(String downloadDir) { this.downloadDir = downloadDir; }

    public int getActiveTasks() { return activeTasks; }
    public void setActiveTasks(int activeTasks) { this.activeTasks = activeTasks; }

    public int getTotalTasks() { return totalTasks; }
    public void setTotalTasks(int totalTasks) { this.totalTasks = totalTasks; }
}
