import { CommonModule } from '@angular/common';
import { HttpClient, HttpClientModule } from '@angular/common/http';
import { Component, OnDestroy, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, HttpClientModule, FormsModule],
  template: `
    <main class="page">
      <header class="hero">
        <div>
          <p class="eyebrow">Control Tower</p>
          <h1>Workflow Health</h1>
          <p class="subtitle">MX trade types, Fide trades, and SLA guardrails in one view.</p>
        </div>
        <div class="chips">
          <div class="chip" *ngFor="let s of summaries">
            <span class="chip-title">{{s.workflow | uppercase}}</span>
            <span class="chip-status" [class.ok]="s.failed === 0" [class.bad]="s.failed > 0">
              {{s.completed}} done / {{s.pending}} pending
            </span>
          </div>
        </div>
      </header>

      <section class="toolbar">
        <div class="actions">
          <button (click)="refresh()">Refresh</button>
          <button class="ghost" *ngIf="autoRefreshId" (click)="stopAutoRefresh()">Pause auto-refresh</button>
          <button class="ghost" *ngIf="!autoRefreshId" (click)="startAutoRefresh()">Auto-refresh</button>
        </div>
        <div class="muted">Live API proxy on :8080. Workflow2/3 surfaced with counts, records, and acks.</div>
      </section>

      <section class="grid summaries" *ngIf="summaries.length">
        <article class="card summary-card" *ngFor="let summary of summaries">
          <div class="summary-header">
            <div class="pill">{{summary.workflow}}</div>
            <span class="muted">{{summary.total}} files</span>
          </div>
          <div class="summary-metrics">
            <div><label>Completed</label><strong>{{summary.completed}}</strong></div>
            <div><label>Pending</label><strong>{{summary.pending}}</strong></div>
            <div><label>Failed</label><strong class="bad">{{summary.failed}}</strong></div>
            <div><label>Records</label><strong>{{summary.processedRecords}} / {{summary.failedRecords}}</strong></div>
          </div>
          <div class="footnotes">
            <span>Parsed: {{summary.parsed}}</span>
            <span>ACKed: {{summary.acked}}</span>
            <span>ACK pending: {{summary.ackPending}}</span>
          </div>
        </article>
      </section>

      <section class="grid">
        <article class="card">
          <div class="card-header">
            <h2>Workflow Instances</h2>
            <small>Latest {{workflows.length}} runs</small>
          </div>
          <table>
            <thead>
            <tr><th>ID</th><th>Name</th><th>Status</th><th>Started</th><th>Completed</th></tr>
            </thead>
            <tbody>
            <tr *ngFor="let wf of workflows">
              <td>{{wf.id}}</td>
              <td>{{wf.workflowName}}</td>
              <td><span class="pill" [class.ok]="wf.status==='COMPLETED'" [class.bad]="wf.status==='FAILED'">{{wf.status}}</span></td>
              <td>{{wf.startedAt | date:'short'}}</td>
              <td>{{wf.completedAt ? (wf.completedAt | date:'short') : '—'}}</td>
            </tr>
            </tbody>
          </table>
        </article>

        <article class="card">
          <div class="card-header">
            <h2>Files (Workflow2 & Workflow3)</h2>
            <div class="filters">
              <label>Workflow
                <select [(ngModel)]="fileWorkflowFilter">
                  <option value="ALL">All</option>
                  <option value="workflow2">workflow2</option>
                  <option value="workflow3">workflow3</option>
                </select>
              </label>
              <label>Status
                <select [(ngModel)]="fileStatusFilter">
                  <option value="ALL">All</option>
                  <option value="RECEIVED">RECEIVED</option>
                  <option value="STORED">STORED</option>
                  <option value="PARSED">PARSED</option>
                  <option value="ACK_PENDING">ACK_PENDING</option>
                  <option value="ACKED">ACKED</option>
                  <option value="FAILED">FAILED</option>
                </select>
              </label>
            </div>
          </div>
          <table>
            <thead>
            <tr><th>ID</th><th>Workflow</th><th>Name</th><th>Status</th><th>Processed</th><th>Failed</th><th>Received</th></tr>
            </thead>
            <tbody>
            <tr *ngFor="let file of filteredFiles()">
              <td>{{file.id}}</td>
              <td>{{file.workflow}}</td>
              <td>{{file.fileName}}</td>
              <td><span class="pill" [class.ok]="file.status==='PARSED' || file.status==='ACKED'" [class.bad]="file.status==='FAILED'">{{file.status}}</span></td>
              <td>{{file.recordsProcessed || 0}}</td>
              <td>{{file.recordsFailed || 0}}</td>
              <td>{{file.receivedAt | date:'short'}}</td>
            </tr>
            </tbody>
          </table>
        </article>
      </section>

      <section class="grid">
        <article class="card">
          <div class="card-header">
            <h2>Trades (Workflow3)</h2>
            <div class="filters">
              <label>Status
                <select [(ngModel)]="tradeStatusFilter">
                  <option value="ALL">All</option>
                  <option value="PENDING_ENRICHMENT">PENDING_ENRICHMENT</option>
                  <option value="SENT">SENT</option>
                  <option value="ACKED">ACKED</option>
                  <option value="FAILED">FAILED</option>
                </select>
              </label>
              <label>Workflow
                <select [(ngModel)]="tradeWorkflowFilter">
                  <option value="ALL">All</option>
                  <option value="workflow3">workflow3</option>
                </select>
              </label>
            </div>
          </div>
          <table>
            <thead>
            <tr><th>Trade ID</th><th>Type</th><th>Status</th><th>File</th><th>Sent</th><th>Acked</th><th>Message</th></tr>
            </thead>
            <tbody>
            <tr *ngFor="let trade of filteredTrades()">
              <td>{{trade.tradeId}}</td>
              <td>{{trade.typeCode}}</td>
              <td><span class="pill" [class.ok]="trade.status==='ACKED'" [class.bad]="trade.status==='FAILED'">{{trade.status}}</span></td>
              <td>{{trade.fileId || '—'}}</td>
              <td>{{trade.sentAt | date:'short'}}</td>
              <td>{{trade.ackedAt ? (trade.ackedAt | date:'short') : '—'}}</td>
              <td>{{trade.statusMessage || '—'}}</td>
            </tr>
            </tbody>
          </table>
        </article>

        <article class="card alerts">
          <div class="card-header">
            <h2>Alerts</h2>
            <label class="filter">
              Severity
              <select [(ngModel)]="severityFilter">
                <option value="ALL">All</option>
                <option value="INFO">INFO</option>
                <option value="WARNING">WARNING</option>
                <option value="CRITICAL">CRITICAL</option>
              </select>
            </label>
          </div>
          <div *ngIf="filteredAlerts().length === 0" class="empty">No alerts 🎉</div>
          <ul>
            <li *ngFor="let alert of filteredAlerts()">
              <span class="pill" [class.bad]="alert.severity==='CRITICAL'" [class.warn]="alert.severity==='WARNING'">{{alert.severity}}</span>
              <div>
                <div class="alert-title">{{alert.type}}</div>
                <div class="alert-body">{{alert.message}}</div>
              </div>
            </li>
          </ul>
        </article>
      </section>
    </main>
  `,
  styles: [`
    .page { font-family: 'Space Grotesk', 'Segoe UI', sans-serif; margin: 0 auto 3rem; max-width: 1180px; color: #0f172a; padding: 0 0.6rem; }
    .hero { background: radial-gradient(circle at 20% 20%, #1e3a8a, #0f172a); color: #e2e8f0; padding: 1.5rem 1.8rem; border-radius: 1rem; display: flex; justify-content: space-between; align-items: center; gap: 1.5rem; box-shadow: 0 20px 50px rgba(15,23,42,0.25); margin-top: 1rem; }
    .eyebrow { letter-spacing: 0.08em; text-transform: uppercase; font-size: 0.75rem; color: #a5b4fc; margin: 0 0 0.1rem; }
    h1 { margin: 0; font-size: 2rem; }
    .subtitle { margin: 0.3rem 0 0; color: #cbd5e1; }
    .chips { display: flex; gap: 0.75rem; flex-wrap: wrap; }
    .chip { background: rgba(255,255,255,0.08); padding: 0.6rem 0.8rem; border-radius: 0.75rem; border: 1px solid rgba(255,255,255,0.15); min-width: 160px; }
    .chip-title { display: block; font-size: 0.85rem; color: #cbd5e1; }
    .chip-status { font-weight: 700; font-size: 0.9rem; display: inline-block; margin-top: 0.2rem; }
    .toolbar { display: flex; justify-content: space-between; align-items: center; gap: 0.6rem; margin-top: 1rem; padding: 0.35rem 0; }
    .actions { display: flex; gap: 0.5rem; align-items: center; }
    button { padding: 0.4rem 0.8rem; border-radius: 0.6rem; border: none; background: #0f172a; color: #fff; font-weight: 600; cursor: pointer; }
    button.ghost { background: #e2e8f0; color: #0f172a; border: 1px solid #cbd5e1; }
    .muted { color: #64748b; font-size: 0.9rem; }
    .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(480px, 1fr)); gap: 1rem; margin-top: 1.2rem; }
    .card { background: #fff; border-radius: 0.9rem; padding: 1rem 1.2rem; border: 1px solid #e2e8f0; box-shadow: 0 10px 40px rgba(15,23,42,0.06); }
    .card-header { display: flex; justify-content: space-between; align-items: center; gap: 0.5rem; margin-bottom: 0.6rem; flex-wrap: wrap; }
    .card-header h2 { margin: 0; font-size: 1.1rem; }
    table { width: 100%; border-collapse: collapse; font-size: 0.95rem; }
    th, td { padding: 0.55rem 0.35rem; border-bottom: 1px solid #e5e7eb; text-align: left; }
    th { color: #475569; text-transform: uppercase; font-size: 0.75rem; letter-spacing: 0.05em; }
    .pill { display: inline-block; padding: 0.2rem 0.55rem; border-radius: 999px; background: #e2e8f0; color: #0f172a; font-weight: 700; font-size: 0.8rem; }
    .pill.ok { background: #dcfce7; color: #15803d; }
    .pill.bad { background: #fee2e2; color: #b91c1c; }
    .pill.warn { background: #fef9c3; color: #b45309; }
    .card.alerts ul { list-style: none; padding: 0; margin: 0; display: grid; gap: 0.6rem; }
    .card.alerts li { display: grid; grid-template-columns: auto 1fr; gap: 0.6rem; align-items: center; padding: 0.6rem; border: 1px dashed #e2e8f0; border-radius: 0.65rem; }
    .alert-title { font-weight: 700; color: #111827; }
    .alert-body { color: #475569; }
    .empty { color: #94a3b8; padding: 0.4rem 0; }
    .filter, .filters { display: flex; align-items: center; gap: 0.4rem; font-size: 0.85rem; color: #475569; }
    .filters { gap: 0.75rem; flex-wrap: wrap; }
    select { padding: 0.3rem 0.4rem; border-radius: 0.5rem; border: 1px solid #cbd5e1; background: #fff; min-width: 140px; }
    .card small { color: #64748b; }
    .summaries .summary-card { min-width: 280px; }
    .summary-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 0.4rem; }
    .summary-metrics { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0.35rem 0.8rem; }
    .summary-metrics label { display: block; color: #64748b; font-size: 0.8rem; }
    .summary-metrics strong { font-size: 1.1rem; color: #0f172a; }
    .summary-metrics .bad { color: #b91c1c; }
    .footnotes { display: flex; gap: 0.6rem; color: #64748b; font-size: 0.85rem; margin-top: 0.4rem; flex-wrap: wrap; }
    @media (max-width: 720px) {
      .hero { flex-direction: column; align-items: flex-start; }
      .grid { grid-template-columns: 1fr; }
    }
  `],
})
export class AppComponent implements OnInit, OnDestroy {
  workflows: any[] = [];
  summaries: any[] = [];
  files: any[] = [];
  trades: any[] = [];
  alerts: any[] = [];
  severityFilter = 'ALL';
  fileWorkflowFilter = 'ALL';
  fileStatusFilter = 'ALL';
  tradeStatusFilter = 'ALL';
  tradeWorkflowFilter = 'ALL';
  autoRefreshId: any;

  constructor(private readonly http: HttpClient) {}

  ngOnInit(): void {
    this.refresh();
    this.startAutoRefresh();
  }

  ngOnDestroy(): void {
    this.stopAutoRefresh();
  }

  refresh(): void {
    this.refreshWorkflows();
    this.refreshSummaries();
    this.refreshFiles();
    this.refreshTrades();
    this.refreshAlerts();
  }

  refreshWorkflows(): void {
    this.http.get<any[]>('/api/workflows').subscribe(data => this.workflows = data || []);
  }

  refreshSummaries(): void {
    this.http.get<any[]>('/api/workflows/status').subscribe(data => this.summaries = data || []);
  }

  refreshFiles(): void {
    this.http.get<any[]>('/api/files/inbox').subscribe(data => this.files = data || []);
  }

  refreshTrades(): void {
    this.http.get<any[]>('/api/trades').subscribe(data => this.trades = data || []);
  }

  refreshAlerts(): void {
    this.http.get<any[]>('/api/alerts').subscribe(data => this.alerts = data || []);
  }

  startAutoRefresh(): void {
    if (this.autoRefreshId) {
      return;
    }
    this.autoRefreshId = setInterval(() => this.refresh(), 60000);
  }

  stopAutoRefresh(): void {
    if (this.autoRefreshId) {
      clearInterval(this.autoRefreshId);
      this.autoRefreshId = undefined;
    }
  }

  filteredAlerts() {
    if (this.severityFilter === 'ALL') {
      return this.alerts;
    }
    return this.alerts.filter((a: any) => a.severity === this.severityFilter);
  }

  filteredFiles() {
    return this.files
      .filter((f: any) => f.workflow === 'workflow2' || f.workflow === 'workflow3')
      .filter((f: any) => this.fileWorkflowFilter === 'ALL' || f.workflow === this.fileWorkflowFilter)
      .filter((f: any) => this.fileStatusFilter === 'ALL' || f.status === this.fileStatusFilter);
  }

  filteredTrades() {
    return this.trades
      .filter((t: any) => this.tradeStatusFilter === 'ALL' || t.status === this.tradeStatusFilter)
      .filter((t: any) => {
        const wf = this.tradeWorkflow(t);
        return this.tradeWorkflowFilter === 'ALL' || wf === this.tradeWorkflowFilter;
      });
  }

  private tradeWorkflow(trade: any): string {
    const file = this.files.find((f: any) => f.id === trade.fileId);
    return file ? file.workflow : 'unknown';
  }
}
