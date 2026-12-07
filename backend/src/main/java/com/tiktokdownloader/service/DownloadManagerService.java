package com.tiktokdownloader.service;

import com.tiktokdownloader.config.AppProperties;
import com.tiktokdownloader.model.BatchDownloadRequest;
import com.tiktokdownloader.model.DownloadTask;
import com.tiktokdownloader.model.TaskStatus;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class DownloadManagerService {

    private final AppProperties props;
    private final YtDlpService ytDlpService;
    private final ExecutorService executor;

    private final Map<String, DownloadTask> tasks = new ConcurrentHashMap<>();
    private final Deque<String> taskOrder = new ConcurrentLinkedDeque<>();
    private final Map<String, AtomicBoolean> cancelFlags = new ConcurrentHashMap<>();
    private final Map<String, AtomicReference<Process>> activeProcesses = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    public DownloadManagerService(AppProperties props, YtDlpService ytDlpService) {
        this.props = props;
        this.ytDlpService = ytDlpService;
        this.executor = Executors.newFixedThreadPool(props.getMaxConcurrentDownloads());
    }

    public SseEmitter registerEmitter() {
        SseEmitter emitter = new SseEmitter(0L);
        emitters.add(emitter);
        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> emitters.remove(emitter));
        emitter.onError(e -> emitters.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("init").data(getAllTasks()));
        } catch (IOException e) {
            emitters.remove(emitter);
        }
        return emitter;
    }

    public Map<String, Object> submitBatch(BatchDownloadRequest req) {
        String batchId = UUID.randomUUID().toString().substring(0, 8);
        List<DownloadTask> created = new ArrayList<>();

        if (req.getUrls() != null) {
            Set<String> uniqueUrls = new LinkedHashSet<>();
            for (String raw : req.getUrls()) {
                if (raw == null) continue;
                String cleaned = raw.trim();
                if (!cleaned.isEmpty() && (cleaned.startsWith("http://") || cleaned.startsWith("https://"))) {
                    uniqueUrls.add(cleaned);
                }
            }

            for (String url : uniqueUrls) {
                DownloadTask task = new DownloadTask();
                task.setId(UUID.randomUUID().toString().substring(0, 12));
                task.setBatchId(batchId);
                task.setUrl(url);
                task.setStatus(TaskStatus.QUEUED);
                task.setStatusDetail("Đang chờ trong hàng đợi...");

                tasks.put(task.getId(), task);
                taskOrder.addFirst(task.getId());
                AtomicBoolean cancelFlag = new AtomicBoolean(false);
                AtomicReference<Process> procRef = new AtomicReference<>();
                cancelFlags.put(task.getId(), cancelFlag);
                activeProcesses.put(task.getId(), procRef);

                created.add(task);
                broadcastTask(task);

                executor.submit(() -> ytDlpService.downloadVideo(
                        task,
                        req.isForceH264(),
                        req.isPreferHd(),
                        req.isSkipExisting(),
                        req.getCookiesText(),
                        req.getSubFolder(),
                        cancelFlag,
                        procRef,
                        this::broadcastTask
                ));
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batchId", batchId);
        result.put("count", created.size());
        result.put("tasks", created);
        return result;
    }

    public List<DownloadTask> getAllTasks() {
        List<DownloadTask> list = new ArrayList<>();
        for (String id : taskOrder) {
            DownloadTask t = tasks.get(id);
            if (t != null) list.add(t);
        }
        return list;
    }

    public int getActiveCount() {
        int count = 0;
        for (DownloadTask t : tasks.values()) {
            if (t.getStatus() == TaskStatus.QUEUED
                    || t.getStatus() == TaskStatus.DOWNLOADING
                    || t.getStatus() == TaskStatus.CONVERTING) {
                count++;
            }
        }
        return count;
    }

    public int getTotalCount() {
        return tasks.size();
    }

    public boolean cancelOrRemoveTask(String taskId) {
        DownloadTask task = tasks.get(taskId);
        if (task == null) return false;

        AtomicBoolean flag = cancelFlags.get(taskId);
        if (flag != null) flag.set(true);

        AtomicReference<Process> procRef = activeProcesses.get(taskId);
        if (procRef != null) {
            Process p = procRef.get();
            if (p != null && p.isAlive()) {
                p.destroyForcibly();
            }
        }

        if (task.getStatus() == TaskStatus.QUEUED || task.getStatus() == TaskStatus.DOWNLOADING || task.getStatus() == TaskStatus.CONVERTING) {
            task.setStatus(TaskStatus.CANCELLED);
            task.setStatusDetail("Đã hủy");
            broadcastTask(task);
        } else {
            tasks.remove(taskId);
            taskOrder.remove(taskId);
            cancelFlags.remove(taskId);
            activeProcesses.remove(taskId);
            broadcastRefresh();
        }
        return true;
    }

    public void clearFinished() {
        List<String> toRemove = new ArrayList<>();
        for (DownloadTask t : tasks.values()) {
            if (t.getStatus() == TaskStatus.COMPLETED
                    || t.getStatus() == TaskStatus.FAILED
                    || t.getStatus() == TaskStatus.SKIPPED
                    || t.getStatus() == TaskStatus.CANCELLED) {
                toRemove.add(t.getId());
            }
        }
        for (String id : toRemove) {
            tasks.remove(id);
            taskOrder.remove(id);
            cancelFlags.remove(id);
            activeProcesses.remove(id);
        }
        broadcastRefresh();
    }

    public Optional<Path> resolveTaskFile(String taskId) {
        DownloadTask t = tasks.get(taskId);
        if (t == null || t.getRelativePath() == null) return Optional.empty();
        Path file = props.getDownloadPath().resolve(t.getRelativePath()).normalize();
        if (!file.startsWith(props.getDownloadPath()) || !Files.exists(file)) {
            return Optional.empty();
        }
        return Optional.of(file);
    }

    public void writeZipForTasks(List<String> taskIds, OutputStream out) throws IOException {
        Set<String> usedNames = new HashSet<>();
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            for (String id : taskIds) {
                Optional<Path> opt = resolveTaskFile(id);
                if (opt.isEmpty()) continue;
                Path file = opt.get();
                String entryName = file.getFileName().toString();
                int dup = 1;
                while (!usedNames.add(entryName)) {
                    entryName = dup++ + "_" + file.getFileName().toString();
                }
                zos.putNextEntry(new ZipEntry(entryName));
                Files.copy(file, zos);
                zos.closeEntry();
            }
            zos.finish();
        }
    }

    public List<String> getCompletedTaskIdsByBatch(String batchId) {
        List<String> ids = new ArrayList<>();
        for (String id : taskOrder) {
            DownloadTask t = tasks.get(id);
            if (t != null && t.getStatus() == TaskStatus.COMPLETED
                    && (batchId == null || batchId.equals(t.getBatchId()))) {
                ids.add(id);
            }
        }
        return ids;
    }

    private void broadcastTask(DownloadTask task) {
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("task").data(task));
            } catch (IOException e) {
                emitters.remove(emitter);
            }
        }
    }

    private void broadcastRefresh() {
        List<DownloadTask> all = getAllTasks();
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("init").data(all));
            } catch (IOException e) {
                emitters.remove(emitter);
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
