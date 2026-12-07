import { Injectable, NgZone } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';

export type TaskStatus =
  | 'QUEUED'
  | 'DOWNLOADING'
  | 'CONVERTING'
  | 'COMPLETED'
  | 'SKIPPED'
  | 'FAILED'
  | 'CANCELLED';

export interface DownloadTask {
  id: string;
  batchId: string;
  url: string;
  videoId?: string;
  title?: string;
  uploader?: string;
  status: TaskStatus;
  progress: number;
  statusDetail?: string;
  codecBefore?: string;
  codecAfter?: string;
  convertedToH264: boolean;
  fileName?: string;
  relativePath?: string;
  fileSize: number;
  errorMessage?: string;
  createdAt?: string;
  updatedAt?: string;
}

export interface ToolStatusResponse {
  ytDlpVersion: string;
  ytDlpAvailable: boolean;
  ffmpegAvailable: boolean;
  ffprobeAvailable: boolean;
  downloadDir: string;
  activeTasks: number;
  totalTasks: number;
}

export interface ChannelVideoItem {
  id: string;
  url: string;
  title: string;
  uploader?: string;
  duration?: number;
  viewCount?: number;
  thumbnail?: string;
  alreadyDownloaded: boolean;
  selected?: boolean;
}

export interface ChannelScanResponse {
  channelUrl: string;
  uploader: string;
  totalFound: number;
  videos: ChannelVideoItem[];
}

export interface BatchDownloadRequest {
  urls: string[];
  forceH264: boolean;
  preferHd: boolean;
  skipExisting: boolean;
  cookiesText?: string;
  subFolder?: string;
}

@Injectable({ providedIn: 'root' })
export class ApiService {
  private readonly baseUrl = '/api';

  constructor(private http: HttpClient, private ngZone: NgZone) {}

  getStatus(): Observable<ToolStatusResponse> {
    return this.http.get<ToolStatusResponse>(`${this.baseUrl}/status`);
  }

  updateYtDlp(): Observable<{ message?: string; error?: string }> {
    return this.http.post<{ message?: string; error?: string }>(`${this.baseUrl}/tools/update-ytdlp`, {});
  }

  scanChannel(channelUrl: string, maxVideos: number, cookiesText: string): Observable<ChannelScanResponse> {
    return this.http.post<ChannelScanResponse>(`${this.baseUrl}/channel/scan`, {
      channelUrl,
      maxVideos,
      cookiesText
    });
  }

  submitBatch(req: BatchDownloadRequest): Observable<{ batchId: string; count: number; tasks: DownloadTask[] }> {
    return this.http.post<{ batchId: string; count: number; tasks: DownloadTask[] }>(
      `${this.baseUrl}/downloads/batch`,
      req
    );
  }

  getDownloads(): Observable<DownloadTask[]> {
    return this.http.get<DownloadTask[]>(`${this.baseUrl}/downloads`);
  }

  cancelOrRemove(id: string): Observable<any> {
    return this.http.delete(`${this.baseUrl}/downloads/${id}`);
  }

  clearFinished(): Observable<any> {
    return this.http.delete(`${this.baseUrl}/downloads/clear`);
  }

  downloadZipBlob(taskIds: string[]): Observable<Blob> {
    return this.http.post(`${this.baseUrl}/files/zip`, { taskIds }, { responseType: 'blob' });
  }

  getFileDownloadUrl(taskId: string): string {
    return `${this.baseUrl}/files/${taskId}`;
  }

  getFilePreviewUrl(taskId: string): string {
    return `${this.baseUrl}/files/${taskId}/preview`;
  }

  getAllZipUrl(): string {
    return `${this.baseUrl}/files/all/zip`;
  }

  connectEventStream(): Observable<{ type: 'init' | 'task'; data: any }> {
    return new Observable((observer) => {
      const es = new EventSource(`${this.baseUrl}/downloads/stream`);

      es.addEventListener('init', (ev: MessageEvent) => {
        this.ngZone.run(() => {
          observer.next({ type: 'init', data: JSON.parse(ev.data) });
        });
      });

      es.addEventListener('task', (ev: MessageEvent) => {
        this.ngZone.run(() => {
          observer.next({ type: 'task', data: JSON.parse(ev.data) });
        });
      });

      es.onerror = () => {
        // EventSource automatically reconnects
      };

      return () => es.close();
    });
  }
}
