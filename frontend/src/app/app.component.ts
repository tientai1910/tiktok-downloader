import { Component, OnDestroy, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Subscription } from 'rxjs';
import {
  ApiService,
  ChannelVideoItem,
  DownloadTask,
  ToolStatusResponse
} from './api.service';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './app.component.html',
  styleUrl: './app.component.css'
})
export class AppComponent implements OnInit, OnDestroy {
  activeTab: 'links' | 'channel' = 'links';

  // Status
  toolStatus: ToolStatusResponse | null = null;
  updatingYtDlp = false;
  toastMessage = '';
  toastType: 'info' | 'success' | 'error' = 'info';

  // Shared options
  forceH264 = true;
  preferHd = false;
  skipExisting = false;
  showCookies = false;
  cookiesText = '';

  // Multi-link tab
  linksInput = '';
  subFolder = '';
  submittingLinks = false;

  // Channel tab
  channelInput = '';
  scanAll = false;
  maxVideos = 30;
  autoDownloadAfterScan = false;
  scanningChannel = false;
  channelError = '';
  scannedUploader = '';
  channelVideos: ChannelVideoItem[] = [];

  // Queue / tasks
  tasks: DownloadTask[] = [];
  previewTask: DownloadTask | null = null;

  private sseSub?: Subscription;
  private pollTimer?: any;
  private toastTimer?: any;

  constructor(private api: ApiService) {}

  ngOnInit(): void {
    this.loadStatus();
    this.refreshDownloads();

    // Auto-poll fallback every 2s so progress always updates reliably even through proxies/tunnels
    this.pollTimer = setInterval(() => {
      if (this.activeCount > 0) {
        this.refreshDownloads();
      }
    }, 2000);

    this.sseSub = this.api.connectEventStream().subscribe((ev) => {
      if (ev.type === 'init') {
        this.tasks = ev.data as DownloadTask[];
      } else if (ev.type === 'task') {
        const updated = ev.data as DownloadTask;
        const idx = this.tasks.findIndex((t) => t.id === updated.id);
        if (idx >= 0) {
          this.tasks[idx] = updated;
        } else {
          this.tasks.unshift(updated);
        }
      }
    });
  }

  ngOnDestroy(): void {
    this.sseSub?.unsubscribe();
    if (this.pollTimer) clearInterval(this.pollTimer);
  }

  refreshDownloads(): void {
    this.api.getDownloads().subscribe({
      next: (list) => (this.tasks = list),
      error: () => {}
    });
  }

  loadStatus(): void {
    this.api.getStatus().subscribe({
      next: (res) => (this.toolStatus = res),
      error: () => {}
    });
  }

  updateYtDlp(): void {
    this.updatingYtDlp = true;
    this.api.updateYtDlp().subscribe({
      next: (res) => {
        this.updatingYtDlp = false;
        this.showToast(res.message || 'Đã cập nhật yt-dlp', 'success');
        this.loadStatus();
      },
      error: (err) => {
        this.updatingYtDlp = false;
        this.showToast(err?.error?.error || 'Lỗi cập nhật yt-dlp', 'error');
      }
    });
  }

  submitLinks(): void {
    const urls = this.linksInput
      .split(/\r?\n/)
      .map((s) => s.trim())
      .filter((s) => s.startsWith('http://') || s.startsWith('https://'));

    if (urls.length === 0) {
      this.showToast('Vui lòng dán ít nhất 1 link TikTok hợp lệ (bắt đầu bằng https://)', 'error');
      return;
    }

    this.submittingLinks = true;
    this.api
      .submitBatch({
        urls,
        forceH264: this.forceH264,
        preferHd: this.preferHd,
        skipExisting: this.skipExisting,
        cookiesText: this.cookiesText.trim() || undefined,
        subFolder: this.subFolder.trim() || undefined
      })
      .subscribe({
        next: (res) => {
          this.submittingLinks = false;
          this.refreshDownloads();
          this.showToast(`Đã thêm ${res.count} video vào hàng đợi tải!`, 'success');
        },
        error: (err) => {
          this.submittingLinks = false;
          this.showToast(err?.error?.error || 'Không thể gửi yêu cầu tải', 'error');
        }
      });
  }

  scanChannel(): void {
    const input = this.channelInput.trim();
    if (!input) {
      this.showToast('Vui lòng nhập link kênh hoặc @username', 'error');
      return;
    }
    this.scanningChannel = true;
    this.channelError = '';
    this.channelVideos = [];
    this.scannedUploader = '';

    const limit = this.scanAll ? 0 : Math.max(1, Number(this.maxVideos) || 30);
    this.api.scanChannel(input, limit, this.cookiesText.trim()).subscribe({
      next: (res) => {
        this.scanningChannel = false;
        this.scannedUploader = res.uploader;
        this.channelVideos = res.videos.map((v) => ({
          ...v,
          selected: this.skipExisting ? !v.alreadyDownloaded : true
        }));
        this.showToast(`Tìm thấy ${res.totalFound} video từ kênh ${res.uploader}`, 'success');
        if (this.autoDownloadAfterScan && this.selectedChannelCount > 0) {
          this.downloadSelectedChannelVideos();
        }
      },
      error: (err) => {
        this.scanningChannel = false;
        this.channelError = err?.error?.error || 'Lỗi quét kênh TikTok';
      }
    });
  }

  selectUnseenChannel(): void {
    this.channelVideos.forEach((v) => (v.selected = !v.alreadyDownloaded));
  }

  toggleAllChannel(checked: boolean): void {
    this.channelVideos.forEach((v) => (v.selected = checked));
  }

  get selectedChannelCount(): number {
    return this.channelVideos.filter((v) => v.selected).length;
  }

  downloadSelectedChannelVideos(): void {
    const urls = this.channelVideos.filter((v) => v.selected).map((v) => v.url);
    if (urls.length === 0) {
      this.showToast('Chưa chọn video nào để tải', 'error');
      return;
    }
    this.api
      .submitBatch({
        urls,
        forceH264: this.forceH264,
        preferHd: this.preferHd,
        skipExisting: this.skipExisting,
        cookiesText: this.cookiesText.trim() || undefined,
        subFolder: this.scannedUploader || undefined
      })
      .subscribe({
        next: (res) => {
          this.refreshDownloads();
          this.showToast(`Đã đưa ${res.count} video của kênh ${this.scannedUploader} vào hàng đợi!`, 'success');
        },
        error: (err) => {
          this.showToast(err?.error?.error || 'Lỗi tạo hàng đợi tải', 'error');
        }
      });
  }

  cancelOrRemove(task: DownloadTask): void {
    this.api.cancelOrRemove(task.id).subscribe();
  }

  clearFinished(): void {
    this.api.clearFinished().subscribe();
  }

  get completedCount(): number {
    return this.tasks.filter((t) => t.status === 'COMPLETED').length;
  }

  get activeCount(): number {
    return this.tasks.filter(
      (t) => t.status === 'QUEUED' || t.status === 'DOWNLOADING' || t.status === 'CONVERTING'
    ).length;
  }

  downloadFileUrl(task: DownloadTask): string {
    return this.api.getFileDownloadUrl(task.id);
  }

  previewFileUrl(task: DownloadTask): string {
    return this.api.getFilePreviewUrl(task.id);
  }

  downloadAllZip(): void {
    window.location.href = this.api.getAllZipUrl();
  }

  openPreview(task: DownloadTask): void {
    this.previewTask = task;
  }

  closePreview(): void {
    this.previewTask = null;
  }

  formatSize(bytes: number): string {
    if (!bytes) return '';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
    return (bytes / (1024 * 1024)).toFixed(2) + ' MB';
  }

  formatDuration(sec?: number): string {
    if (!sec) return '--:--';
    const m = Math.floor(sec / 60);
    const s = Math.floor(sec % 60);
    return `${m}:${s < 10 ? '0' : ''}${s}`;
  }

  formatViews(v?: number): string {
    if (!v) return '';
    if (v >= 1_000_000) return (v / 1_000_000).toFixed(1) + 'M';
    if (v >= 1_000) return (v / 1_000).toFixed(1) + 'K';
    return String(v);
  }

  statusLabel(status: string): string {
    switch (status) {
      case 'QUEUED': return 'Chờ tải';
      case 'DOWNLOADING': return 'Đang tải';
      case 'CONVERTING': return 'Convert H.264';
      case 'COMPLETED': return 'Hoàn tất';
      case 'SKIPPED': return 'Đã có';
      case 'FAILED': return 'Lỗi';
      case 'CANCELLED': return 'Đã hủy';
      default: return status;
    }
  }

  private showToast(msg: string, type: 'info' | 'success' | 'error'): void {
    this.toastMessage = msg;
    this.toastType = type;
    if (this.toastTimer) clearTimeout(this.toastTimer);
    this.toastTimer = setTimeout(() => (this.toastMessage = ''), 5000);
  }
}
