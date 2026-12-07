package com.tiktokdownloader.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Configuration
public class AppProperties {

    @Value("${app.base-dir:D:/tiktok-downloader}")
    private String baseDir;

    @Value("${app.max-concurrent-downloads:2}")
    private int maxConcurrentDownloads;

    private Path basePath;
    private Path binPath;
    private Path downloadPath;

    @PostConstruct
    public void init() throws IOException {
        this.basePath = Paths.get(baseDir).toAbsolutePath().normalize();
        this.binPath = this.basePath.resolve("bin");
        this.downloadPath = this.basePath.resolve("downloads");
        Files.createDirectories(this.binPath);
        Files.createDirectories(this.downloadPath);
    }

    public Path getBasePath() {
        return basePath;
    }

    public Path getBinPath() {
        return binPath;
    }

    public Path getDownloadPath() {
        return downloadPath;
    }

    public Path getYtDlpExecutable() {
        Path exe = binPath.resolve("yt-dlp.exe");
        return Files.exists(exe) ? exe : Paths.get("yt-dlp");
    }

    public Path getFfmpegExecutable() {
        Path exe = binPath.resolve("ffmpeg.exe");
        return Files.exists(exe) ? exe : Paths.get("ffmpeg");
    }

    public Path getFfprobeExecutable() {
        Path exe = binPath.resolve("ffprobe.exe");
        return Files.exists(exe) ? exe : Paths.get("ffprobe");
    }

    public Path getArchiveFile() {
        return downloadPath.resolve("archive.txt");
    }

    public int getMaxConcurrentDownloads() {
        return Math.max(1, Math.min(maxConcurrentDownloads, 4));
    }
}
