package com.tiktokdownloader.controller;

import com.tiktokdownloader.model.*;
import com.tiktokdownloader.service.DownloadManagerService;
import com.tiktokdownloader.service.YtDlpService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final YtDlpService ytDlpService;
    private final DownloadManagerService downloadManager;

    public ApiController(YtDlpService ytDlpService, DownloadManagerService downloadManager) {
        this.ytDlpService = ytDlpService;
        this.downloadManager = downloadManager;
    }

    @GetMapping("/status")
    public ToolStatusResponse status() {
        return ytDlpService.getToolStatus(downloadManager.getActiveCount(), downloadManager.getTotalCount());
    }

    @PostMapping("/tools/update-ytdlp")
    public ResponseEntity<Map<String, String>> updateYtDlp() {
        try {
            String output = ytDlpService.updateYtDlp();
            return ResponseEntity.ok(Map.of("message", output));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/channel/scan")
    public ResponseEntity<?> scanChannel(@RequestBody ChannelScanRequest req) {
        if (req.getChannelUrl() == null || req.getChannelUrl().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Vui lòng nhập link kênh hoặc @username"));
        }
        try {
            ChannelScanResponse resp = ytDlpService.scanChannel(req);
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/downloads/batch")
    public ResponseEntity<?> submitBatch(@RequestBody BatchDownloadRequest req) {
        if (req.getUrls() == null || req.getUrls().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Danh sách link trống"));
        }
        return ResponseEntity.ok(downloadManager.submitBatch(req));
    }

    @GetMapping("/downloads")
    public List<DownloadTask> listDownloads() {
        return downloadManager.getAllTasks();
    }

    @GetMapping(value = "/downloads/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamDownloads(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return downloadManager.registerEmitter();
    }

    @DeleteMapping("/downloads/{id}")
    public ResponseEntity<?> cancelOrRemove(@PathVariable String id) {
        boolean ok = downloadManager.cancelOrRemoveTask(id);
        return ok ? ResponseEntity.ok(Map.of("removed", true)) : ResponseEntity.notFound().build();
    }

    @DeleteMapping("/downloads/clear")
    public ResponseEntity<?> clearFinished() {
        downloadManager.clearFinished();
        return ResponseEntity.ok(Map.of("cleared", true));
    }

    @GetMapping("/files/{taskId}")
    public ResponseEntity<Resource> downloadFile(@PathVariable String taskId) {
        Optional<Path> opt = downloadManager.resolveTaskFile(taskId);
        if (opt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        Path file = opt.get();
        String encoded = URLEncoder.encode(file.getFileName().toString(), StandardCharsets.UTF_8).replace("+", "%20");
        Resource res = new FileSystemResource(file);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("video/mp4"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .body(res);
    }

    @GetMapping("/files/{taskId}/preview")
    public ResponseEntity<Resource> previewFile(@PathVariable String taskId) {
        Optional<Path> opt = downloadManager.resolveTaskFile(taskId);
        if (opt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        Resource res = new FileSystemResource(opt.get());
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("video/mp4"))
                .body(res);
    }

    @PostMapping("/files/zip")
    public void downloadSelectedZip(@RequestBody Map<String, List<String>> body, HttpServletResponse response) throws IOException {
        List<String> taskIds = body.get("taskIds");
        if (taskIds == null || taskIds.isEmpty()) {
            taskIds = downloadManager.getCompletedTaskIdsByBatch(null);
        }
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"tiktok_videos.zip\"");
        downloadManager.writeZipForTasks(taskIds, response.getOutputStream());
    }

    @GetMapping("/files/all/zip")
    public void downloadAllCompletedZip(HttpServletResponse response) throws IOException {
        List<String> taskIds = downloadManager.getCompletedTaskIdsByBatch(null);
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"tiktok_all_videos.zip\"");
        downloadManager.writeZipForTasks(taskIds, response.getOutputStream());
    }
}
