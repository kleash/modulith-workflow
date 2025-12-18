import { CommonModule } from '@angular/common';
import { HttpClient, HttpClientModule, HttpParams } from '@angular/common/http';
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
          <h1>Workflow Health + Recovery Ops</h1>
          <p class="subtitle">Monitor, intervene, and recover safely across W1/W2/W3.</p>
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
        <div class="muted">Live API proxy on :8080. Ops actions emit audit trails and state changes.</div>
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
        <article class="card radar">
          <div class="card-header">
            <h2>Stuck Radar</h2>
            <small>Signals worth triage</small>
          </div>
          <div class="radar-grid">
            <div>
              <h3>Files</h3>
              <div *ngIf="stuckFiles().length === 0" class="empty">No stuck files</div>
              <ul>
                <li *ngFor="let file of stuckFiles()">
                  <span class="pill warn">{{file.status}}</span>
                  <span>#{{file.id}} {{file.fileName}}</span>
                </li>
              </ul>
            </div>
            <div>
              <h3>Trades</h3>
              <div *ngIf="stuckTrades().length === 0" class="empty">No stuck trades</div>
              <ul>
                <li *ngFor="let trade of stuckTrades()">
                  <span class="pill warn">{{trade.status}}</span>
                  <span>{{trade.tradeId}} (file {{trade.fileId || 'n/a'}})</span>
                </li>
              </ul>
            </div>
          </div>
        </article>
      </section>

      <section class="grid ops-grid">
        <article class="card ops-card">
          <div class="card-header">
            <h2>Ops Target</h2>
            <small>State snapshot</small>
          </div>
          <div class="form-grid">
            <label>File ID
              <input type="number" [(ngModel)]="opsFileId" data-testid="ops-file-id" placeholder="e.g. 42">
            </label>
            <label>Reason
              <input [(ngModel)]="opsReason" data-testid="ops-reason" placeholder="why now">
            </label>
            <label class="toggle">
              <input type="checkbox" [(ngModel)]="opsDryRun" data-testid="ops-dry-run">
              Dry-run
            </label>
            <label class="toggle">
              <input type="checkbox" [(ngModel)]="opsForce" data-testid="ops-force">
              Force (admin)
            </label>
          </div>
          <div class="button-row">
            <button (click)="loadFileDetails()" data-testid="ops-load-file">Load file state</button>
            <button class="ghost" (click)="clearOpsLog()" data-testid="ops-clear-log">Clear feed</button>
          </div>
          <div *ngIf="selectedFile" class="state-panel" data-testid="ops-state-panel">
            <div class="state-row">
              <span class="label">Workflow</span>
              <span class="value">{{selectedFile.workflow}}</span>
            </div>
            <div class="state-row">
              <span class="label">Status</span>
              <span class="value">
                <span class="pill" [class.ok]="selectedFile.status==='EXPORTED' || selectedFile.status==='PARSED'" [class.bad]="selectedFile.status==='FAILED'">
                  {{selectedFile.status}}
                </span>
              </span>
            </div>
            <div class="state-row">
              <span class="label">Attempt</span>
              <span class="value">{{selectedFile.attempt || 1}}</span>
            </div>
            <div class="state-row">
              <span class="label">Flags</span>
              <span class="value">P:{{selectedFile.paused}} I:{{selectedFile.ignored}} F:{{selectedFile.forceComplete}}</span>
            </div>
          </div>
        </article>

        <article class="card ops-card">
          <div class="card-header">
            <h2>Workflow2 Retry</h2>
            <small>Parse replay</small>
          </div>
          <div class="form-grid">
            <label>Replace Artifact ID
              <input type="number" [(ngModel)]="w2ReplaceArtifactId" data-testid="w2-replace-artifact" placeholder="optional">
            </label>
          </div>
          <div class="button-row">
            <button (click)="retryWorkflow2Parse()" data-testid="w2-retry-parse">Retry parse</button>
          </div>
          <p class="hint">Uses archived payload if no replacement artifact is provided.</p>
        </article>

        <article class="card ops-card">
          <div class="card-header">
            <h2>Workflow3 Actions</h2>
            <small>Retries, state, backfill</small>
          </div>
          <div class="form-grid">
            <label>Type Codes (csv)
              <input [(ngModel)]="w3TypeCodes" data-testid="w3-type-codes" placeholder="EQ,FUT">
            </label>
            <label>Trade IDs (csv)
              <input [(ngModel)]="w3TradeIds" data-testid="w3-trade-ids" placeholder="T1,T2">
            </label>
          </div>
          <div class="button-row">
            <button (click)="retryWorkflow3Archive()" data-testid="w3-retry-archive">Retry archive</button>
            <button (click)="retryWorkflow3Parse()" data-testid="w3-retry-parse">Retry parse</button>
            <button (click)="retryWorkflow3TypeRequests()" data-testid="w3-retry-type">Resubmit types</button>
            <button (click)="retryWorkflow3Send()" data-testid="w3-retry-send">Retry send trades</button>
            <button (click)="retryWorkflow3Export()" data-testid="w3-retry-export">Retry export</button>
          </div>
          <div class="button-row state-buttons">
            <button class="ghost" (click)="changeWorkflow3State('pause')" data-testid="w3-state-pause">Pause</button>
            <button class="ghost" (click)="changeWorkflow3State('resume')" data-testid="w3-state-resume">Resume</button>
            <button class="ghost" (click)="changeWorkflow3State('reset')" data-testid="w3-state-reset">Reset</button>
            <button class="ghost" (click)="changeWorkflow3State('ignore')" data-testid="w3-state-ignore">Ignore</button>
            <button class="ghost" (click)="changeWorkflow3State('force-complete')" data-testid="w3-state-force">Force complete</button>
          </div>
          <div class="form-grid">
            <label>Backfill older than (minutes)
              <input type="number" [(ngModel)]="w3BackfillOlder" data-testid="w3-backfill-older" min="1">
            </label>
            <label>Limit
              <input type="number" [(ngModel)]="w3BackfillLimit" data-testid="w3-backfill-limit" min="1">
            </label>
          </div>
          <div class="button-row">
            <button (click)="backfillWorkflow3WaitingAcks()" data-testid="w3-backfill">Backfill waiting ACKs</button>
          </div>
          <div class="ops-feed" data-testid="ops-feed">
            <div *ngIf="opsLog.length === 0" class="empty">No ops activity yet</div>
            <div class="ops-entry" *ngFor="let entry of opsLog">
              <span class="pill" [class.ok]="entry.ok" [class.bad]="!entry.ok">{{entry.ok ? 'OK' : 'FAIL'}}</span>
              <div>
                <div class="ops-title">{{entry.action}}</div>
                <div class="ops-meta">{{entry.message}}</div>
              </div>
              <span class="ops-time">{{entry.at | date:'shortTime'}}</span>
            </div>
          </div>
        </article>

        <article class="card ops-card">
          <div class="card-header">
            <h2>Manual ACK</h2>
            <small>Inject Murex responses</small>
          </div>
          <div class="form-grid">
            <label>Correlation ID
              <input [(ngModel)]="ackCorrelationId" data-testid="w3-ack-correlation" placeholder="Trade correlation">
            </label>
            <label>Status
              <select [(ngModel)]="ackStatus" data-testid="w3-ack-status">
                <option value="ACK">ACK</option>
                <option value="OK">OK</option>
                <option value="NACK">NACK</option>
              </select>
            </label>
            <label>Message
              <input [(ngModel)]="ackMessage" data-testid="w3-ack-message" placeholder="Optional message">
            </label>
            <label>Reason
              <input [(ngModel)]="ackReason" data-testid="w3-ack-reason" placeholder="why now">
            </label>
            <label class="toggle">
              <input type="checkbox" [(ngModel)]="ackDryRun" data-testid="w3-ack-dry-run">
              Dry-run
            </label>
            <label class="toggle">
              <input type="checkbox" [(ngModel)]="ackForce" data-testid="w3-ack-force">
              Force (admin)
            </label>
          </div>
          <div class="button-row">
            <button (click)="manualAck()" data-testid="w3-manual-ack">Inject ACK</button>
          </div>
        </article>

        <article class="card ops-card">
          <div class="card-header">
            <h2>Repair Toolkit</h2>
            <small>Patch records safely</small>
          </div>
          <div class="repair-block">
            <h3>Workflow2 Trade Type</h3>
            <div class="form-grid">
              <label>Patch Type
                <select [(ngModel)]="w2RepairPatchType" data-testid="w2-repair-patch-type">
                  <option value="REPLACE">REPLACE</option>
                  <option value="JSON_PATCH">JSON_PATCH</option>
                </select>
              </label>
              <label>Target Code (JSON Patch)
                <input [(ngModel)]="w2RepairTargetCode" data-testid="w2-repair-target">
              </label>
              <label>Reason
                <input [(ngModel)]="w2RepairReason" data-testid="w2-repair-reason" placeholder="why change">
              </label>
              <label class="toggle">
                <input type="checkbox" [(ngModel)]="w2RepairDryRun" data-testid="w2-repair-dry-run">
                Dry-run
              </label>
            </div>
            <label>Patch JSON
              <textarea [(ngModel)]="w2RepairPatch" rows="4" data-testid="w2-repair-patch"></textarea>
            </label>
            <div class="button-row">
              <button (click)="repairTradeTypes()" data-testid="w2-repair-submit">Apply repair</button>
            </div>
          </div>
          <div class="divider"></div>
          <div class="repair-block">
            <h3>Workflow3 Trades</h3>
            <div class="form-grid">
              <label>Trade IDs (csv)
                <input [(ngModel)]="w3RepairTradeIds" data-testid="w3-repair-ids" placeholder="T1,T2">
              </label>
              <label>Patch Type
                <select [(ngModel)]="w3RepairPatchType" data-testid="w3-repair-patch-type">
                  <option value="REPLACE">REPLACE</option>
                  <option value="JSON_PATCH">JSON_PATCH</option>
                </select>
              </label>
              <label>Reason
                <input [(ngModel)]="w3RepairReason" data-testid="w3-repair-reason" placeholder="why change">
              </label>
              <label class="toggle">
                <input type="checkbox" [(ngModel)]="w3RepairDryRun" data-testid="w3-repair-dry-run">
                Dry-run
              </label>
            </div>
            <label>Patch JSON
              <textarea [(ngModel)]="w3RepairPatch" rows="4" data-testid="w3-repair-patch"></textarea>
            </label>
            <div class="button-row">
              <button (click)="repairTrades()" data-testid="w3-repair-submit">Apply repair</button>
            </div>
          </div>
        </article>

        <article class="card ops-card">
          <div class="card-header">
            <h2>Artifacts</h2>
            <small>List + download</small>
          </div>
          <div class="form-grid">
            <label>Workflow
              <select [(ngModel)]="artifactWorkflow" data-testid="artifact-workflow">
                <option value="workflow1">workflow1</option>
                <option value="workflow2">workflow2</option>
                <option value="workflow3">workflow3</option>
              </select>
            </label>
            <label>File ID
              <input type="number" [(ngModel)]="artifactFileId" data-testid="artifact-file-id" placeholder="file id">
            </label>
            <label>Stage
              <select [(ngModel)]="artifactStage" data-testid="artifact-stage">
                <option *ngFor="let stage of artifactStages" [value]="stage">{{stage}}</option>
              </select>
            </label>
            <label>Attempt
              <input type="number" [(ngModel)]="artifactAttempt" data-testid="artifact-attempt" placeholder="optional">
            </label>
          </div>
          <div class="button-row">
            <button (click)="loadArtifacts()" data-testid="artifact-list">List artifacts</button>
            <button class="ghost" (click)="downloadArtifactByStage()" data-testid="artifact-download">Download by stage</button>
          </div>
          <div *ngIf="artifactStatus" class="status">{{artifactStatus}}</div>
          <ul class="artifact-list">
            <li *ngFor="let artifact of artifacts">
              <div>
                <strong>{{artifact.stage}}</strong> attempt {{artifact.attempt}} ({{artifact.sizeBytes || 0}} bytes)
              </div>
              <button class="ghost" (click)="downloadArtifact(artifact)" [attr.data-testid]="'artifact-download-' + artifact.id">Download</button>
            </li>
          </ul>
        </article>

        <article class="card ops-card">
          <div class="card-header">
            <h2>Audit Trail</h2>
            <small>OPS_ADMIN only</small>
          </div>
          <div class="form-grid">
            <label>File ID
              <input type="number" [(ngModel)]="auditFileId" data-testid="audit-file-id" placeholder="file id">
            </label>
            <label>Action
              <input [(ngModel)]="auditAction" data-testid="audit-action" placeholder="W3_ACK_INJECTED">
            </label>
            <label>Correlation ID
              <input [(ngModel)]="auditCorrelationId" data-testid="audit-correlation" placeholder="corr id">
            </label>
            <label>Limit
              <input type="number" [(ngModel)]="auditLimit" data-testid="audit-limit" min="1">
            </label>
          </div>
          <div class="button-row">
            <button (click)="loadAudit()" data-testid="audit-search">Search audit</button>
          </div>
          <div *ngIf="audits.length === 0" class="empty">No audit entries</div>
          <ul class="audit-list">
            <li *ngFor="let audit of audits">
              <span class="pill">{{audit.action}}</span>
              <div>
                <div class="audit-title">{{audit.reason || 'n/a'}}</div>
                <div class="audit-meta">{{audit.actor}} - {{audit.createdAt | date:'short'}}</div>
              </div>
            </li>
          </ul>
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
          <div *ngIf="filteredAlerts().length === 0" class="empty">No alerts</div>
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
    :host {
      --ink: #0f172a;
      --ink-soft: #1f2937;
      --muted: #64748b;
      --accent: #f97316;
      --accent-2: #0ea5e9;
      --accent-3: #14b8a6;
      --bg: #f8fafc;
      --card: #ffffff;
      --stroke: #e2e8f0;
      --ok: #15803d;
      --warn: #b45309;
      --bad: #b91c1c;
      display: block;
      background: radial-gradient(circle at 10% 20%, #fff7ed, #f8fafc 40%, #eef2ff 100%);
      min-height: 100vh;
    }
    .page { font-family: 'Space Grotesk', 'Segoe UI', sans-serif; margin: 0 auto 3rem; max-width: 1220px; color: var(--ink); padding: 0 0.8rem 3rem; }
    .hero { background: linear-gradient(135deg, #0f172a 0%, #1e293b 45%, #0f172a 100%); color: #e2e8f0; padding: 1.5rem 1.8rem; border-radius: 1rem; display: flex; justify-content: space-between; align-items: center; gap: 1.5rem; box-shadow: 0 20px 50px rgba(15,23,42,0.25); margin-top: 1rem; position: relative; overflow: hidden; }
    .hero::after { content: ''; position: absolute; width: 320px; height: 320px; right: -120px; top: -120px; background: radial-gradient(circle, rgba(249,115,22,0.35), transparent 70%); }
    .eyebrow { letter-spacing: 0.08em; text-transform: uppercase; font-size: 0.75rem; color: #a5b4fc; margin: 0 0 0.1rem; }
    h1 { margin: 0; font-size: 2.1rem; }
    .subtitle { margin: 0.3rem 0 0; color: #cbd5e1; }
    .chips { display: flex; gap: 0.75rem; flex-wrap: wrap; }
    .chip { background: rgba(255,255,255,0.08); padding: 0.6rem 0.8rem; border-radius: 0.75rem; border: 1px solid rgba(255,255,255,0.15); min-width: 160px; }
    .chip-title { display: block; font-size: 0.85rem; color: #cbd5e1; }
    .chip-status { font-weight: 700; font-size: 0.9rem; display: inline-block; margin-top: 0.2rem; }
    .toolbar { display: flex; justify-content: space-between; align-items: center; gap: 0.6rem; margin-top: 1rem; padding: 0.35rem 0; }
    .actions { display: flex; gap: 0.5rem; align-items: center; }
    button { padding: 0.45rem 0.9rem; border-radius: 0.7rem; border: none; background: var(--ink); color: #fff; font-weight: 600; cursor: pointer; transition: transform 0.2s ease, box-shadow 0.2s ease; }
    button:hover { transform: translateY(-1px); box-shadow: 0 8px 18px rgba(15,23,42,0.2); }
    button.ghost { background: #e2e8f0; color: var(--ink); border: 1px solid #cbd5e1; }
    .muted { color: var(--muted); font-size: 0.9rem; }
    .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(320px, 1fr)); gap: 1rem; margin-top: 1.2rem; }
    .ops-grid { margin-top: 1.5rem; }
    .card { background: var(--card); border-radius: 0.9rem; padding: 1rem 1.2rem; border: 1px solid var(--stroke); box-shadow: 0 10px 40px rgba(15,23,42,0.06); }
    .card-header { display: flex; justify-content: space-between; align-items: center; gap: 0.5rem; margin-bottom: 0.6rem; flex-wrap: wrap; }
    .card-header h2 { margin: 0; font-size: 1.1rem; }
    .card small { color: var(--muted); }
    table { width: 100%; border-collapse: collapse; font-size: 0.95rem; }
    th, td { padding: 0.55rem 0.35rem; border-bottom: 1px solid #e5e7eb; text-align: left; }
    th { color: #475569; text-transform: uppercase; font-size: 0.75rem; letter-spacing: 0.05em; }
    .pill { display: inline-block; padding: 0.2rem 0.55rem; border-radius: 999px; background: #e2e8f0; color: var(--ink); font-weight: 700; font-size: 0.8rem; }
    .pill.ok { background: #dcfce7; color: var(--ok); }
    .pill.bad { background: #fee2e2; color: var(--bad); }
    .pill.warn { background: #fef9c3; color: var(--warn); }
    .card.alerts ul, .artifact-list, .audit-list { list-style: none; padding: 0; margin: 0; display: grid; gap: 0.6rem; }
    .card.alerts li { display: grid; grid-template-columns: auto 1fr; gap: 0.6rem; align-items: center; padding: 0.6rem; border: 1px dashed #e2e8f0; border-radius: 0.65rem; }
    .alert-title { font-weight: 700; color: #111827; }
    .alert-body { color: #475569; }
    .empty { color: #94a3b8; padding: 0.4rem 0; }
    .filter, .filters { display: flex; align-items: center; gap: 0.4rem; font-size: 0.85rem; color: #475569; }
    .filters { gap: 0.75rem; flex-wrap: wrap; }
    select, input, textarea { padding: 0.35rem 0.5rem; border-radius: 0.6rem; border: 1px solid #cbd5e1; background: #fff; width: 100%; box-sizing: border-box; font-family: inherit; }
    textarea { resize: vertical; }
    .summaries .summary-card { min-width: 280px; }
    .summary-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 0.4rem; }
    .summary-metrics { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0.35rem 0.8rem; }
    .summary-metrics label { display: block; color: var(--muted); font-size: 0.8rem; }
    .summary-metrics strong { font-size: 1.1rem; color: var(--ink); }
    .summary-metrics .bad { color: var(--bad); }
    .footnotes { display: flex; gap: 0.6rem; color: var(--muted); font-size: 0.85rem; margin-top: 0.4rem; flex-wrap: wrap; }
    .form-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 0.6rem; margin-bottom: 0.6rem; }
    .button-row { display: flex; flex-wrap: wrap; gap: 0.5rem; margin-bottom: 0.6rem; }
    .toggle { display: flex; align-items: center; gap: 0.4rem; font-size: 0.85rem; }
    .toggle input { width: auto; }
    .ops-feed { border-top: 1px solid #e2e8f0; padding-top: 0.6rem; display: grid; gap: 0.5rem; }
    .ops-entry { display: grid; grid-template-columns: auto 1fr auto; gap: 0.6rem; align-items: center; background: #f8fafc; padding: 0.5rem 0.6rem; border-radius: 0.6rem; }
    .ops-title { font-weight: 700; }
    .ops-meta { color: var(--muted); font-size: 0.85rem; }
    .ops-time { color: var(--muted); font-size: 0.75rem; }
    .state-panel { background: #f8fafc; padding: 0.6rem; border-radius: 0.7rem; border: 1px dashed #e2e8f0; display: grid; gap: 0.4rem; }
    .state-row { display: flex; justify-content: space-between; font-size: 0.9rem; }
    .state-row .label { color: var(--muted); }
    .radar-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 0.8rem; }
    .radar ul { list-style: none; padding: 0; margin: 0; display: grid; gap: 0.4rem; }
    .radar li { display: flex; gap: 0.4rem; align-items: center; }
    .hint { color: var(--muted); font-size: 0.85rem; margin: 0; }
    .repair-block h3 { margin: 0 0 0.4rem; }
    .divider { height: 1px; background: #e2e8f0; margin: 0.6rem 0; }
    .artifact-list li, .audit-list li { display: flex; justify-content: space-between; align-items: center; gap: 0.6rem; padding: 0.5rem; border: 1px solid #e2e8f0; border-radius: 0.6rem; }
    .audit-list li { justify-content: flex-start; }
    .audit-title { font-weight: 700; }
    .audit-meta { color: var(--muted); font-size: 0.8rem; }
    .status { color: var(--accent-2); font-weight: 600; margin-bottom: 0.4rem; }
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
  audits: any[] = [];
  artifacts: any[] = [];

  severityFilter = 'ALL';
  fileWorkflowFilter = 'ALL';
  fileStatusFilter = 'ALL';
  tradeStatusFilter = 'ALL';
  tradeWorkflowFilter = 'ALL';
  autoRefreshId: any;

  opsFileId?: number;
  opsReason = '';
  opsDryRun = true;
  opsForce = false;
  opsLog: { action: string; ok: boolean; message: string; at: Date }[] = [];
  selectedFile: any;

  w2ReplaceArtifactId?: number;

  w3TypeCodes = '';
  w3TradeIds = '';
  w3BackfillOlder = 15;
  w3BackfillLimit = 25;

  ackCorrelationId = '';
  ackStatus = 'ACK';
  ackMessage = '';
  ackReason = '';
  ackDryRun = false;
  ackForce = false;

  w2RepairPatchType = 'REPLACE';
  w2RepairTargetCode = '';
  w2RepairPatch = '{"code":"EQ","description":"Equity"}';
  w2RepairReason = '';
  w2RepairDryRun = true;

  w3RepairPatchType = 'REPLACE';
  w3RepairTradeIds = '';
  w3RepairPatch = '{"status":"TYPE_READY"}';
  w3RepairReason = '';
  w3RepairDryRun = true;

  artifactWorkflow = 'workflow3';
  artifactFileId?: number;
  artifactStage = 'ARCHIVE';
  artifactAttempt?: number;
  artifactStatus = '';
  artifactStages = ['RAW', 'ARCHIVE', 'PARSED', 'TRANSFORMED', 'TYPE_REQUESTS', 'KAFKA_PAYLOAD', 'ACK', 'EXPORT'];

  auditFileId?: number;
  auditAction = '';
  auditCorrelationId = '';
  auditLimit = 50;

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

  stuckFiles() {
    const stuckStatuses = new Set(['FAILED', 'SLA_BREACHED', 'AWAITING_ACKS', 'EXPORT_PENDING', 'PARTIAL_EXPORTED']);
    return this.files.filter((f: any) => stuckStatuses.has(f.status)).slice(0, 6);
  }

  stuckTrades() {
    const stuckStatuses = new Set(['TYPE_PENDING', 'TYPE_REQUESTED', 'SENT_MUREX', 'MUREX_FAILED']);
    return this.trades.filter((t: any) => stuckStatuses.has(t.status)).slice(0, 6);
  }

  loadFileDetails(): void {
    const fileId = this.opsFileId;
    if (!fileId) {
      this.recordOps('Load file state', false, 'File ID required');
      return;
    }
    this.http.get<any>(`/api/workflows/${fileId}`).subscribe({
      next: data => {
        this.selectedFile = data;
        this.recordOps('Load file state', true, `Loaded file ${fileId}`);
      },
      error: err => this.recordOps('Load file state', false, this.extractError(err))
    });
  }

  clearOpsLog(): void {
    this.opsLog = [];
  }

  retryWorkflow2Parse(): void {
    const fileId = this.opsFileId;
    if (!fileId) {
      this.recordOps('W2 retry parse', false, 'File ID required');
      return;
    }
    const body: any = {
      replaceArtifactId: this.w2ReplaceArtifactId || null,
      dryRun: this.opsDryRun,
      reason: this.opsReason || 'ops'
    };
    this.postOps('W2 retry parse', `/ops/workflow2/files/${fileId}/retry/parse`, body);
  }

  retryWorkflow3Archive(): void {
    const fileId = this.opsFileId;
    if (!fileId) {
      this.recordOps('W3 retry archive', false, 'File ID required');
      return;
    }
    const body = { source: 'ARCHIVE', force: this.opsForce, dryRun: this.opsDryRun, reason: this.opsReason || 'ops' };
    this.postOps('W3 retry archive', `/ops/workflow3/files/${fileId}/retry/archive`, body);
  }

  retryWorkflow3Parse(): void {
    const fileId = this.opsFileId;
    if (!fileId) {
      this.recordOps('W3 retry parse', false, 'File ID required');
      return;
    }
    const body = { replaceArtifactId: null, dryRun: this.opsDryRun, reason: this.opsReason || 'ops' };
    this.postOps('W3 retry parse', `/ops/workflow3/files/${fileId}/retry/parse`, body);
  }

  retryWorkflow3TypeRequests(): void {
    const fileId = this.opsFileId;
    if (!fileId) {
      this.recordOps('W3 type requests', false, 'File ID required');
      return;
    }
    const body = {
      typeCodes: this.parseCsv(this.w3TypeCodes),
      force: this.opsForce,
      dryRun: this.opsDryRun,
      reason: this.opsReason || 'ops'
    };
    this.postOps('W3 type requests', `/ops/workflow3/files/${fileId}/retry/type-requests`, body);
  }

  retryWorkflow3Send(): void {
    const fileId = this.opsFileId;
    if (!fileId) {
      this.recordOps('W3 retry send', false, 'File ID required');
      return;
    }
    const body = {
      tradeIds: this.parseCsv(this.w3TradeIds),
      force: this.opsForce,
      dryRun: this.opsDryRun,
      reason: this.opsReason || 'ops'
    };
    this.postOps('W3 retry send', `/ops/workflow3/files/${fileId}/retry/send-trades`, body);
  }

  retryWorkflow3Export(): void {
    const fileId = this.opsFileId;
    if (!fileId) {
      this.recordOps('W3 retry export', false, 'File ID required');
      return;
    }
    const body = { force: this.opsForce, dryRun: this.opsDryRun, reason: this.opsReason || 'ops' };
    this.postOps('W3 retry export', `/ops/workflow3/files/${fileId}/retry/export`, body);
  }

  changeWorkflow3State(action: string): void {
    const fileId = this.opsFileId;
    if (!fileId) {
      this.recordOps('W3 state change', false, 'File ID required');
      return;
    }
    const body = { dryRun: this.opsDryRun, reason: this.opsReason || 'ops' };
    this.postOps(`W3 state ${action}`, `/ops/workflow3/files/${fileId}/state/${action}`, body);
  }

  backfillWorkflow3WaitingAcks(): void {
    const body = {
      olderThanMinutes: this.w3BackfillOlder,
      limit: this.w3BackfillLimit,
      dryRun: this.opsDryRun,
      reason: this.opsReason || 'ops'
    };
    this.postOps('W3 backfill acks', '/ops/workflow3/backfill/waiting-acks', body);
  }

  manualAck(): void {
    if (!this.ackCorrelationId) {
      this.recordOps('Manual ACK', false, 'Correlation ID required');
      return;
    }
    const body = {
      correlationId: this.ackCorrelationId,
      target: 'MUREX',
      status: this.ackStatus,
      message: this.ackMessage || null,
      payload: null,
      force: this.ackForce,
      dryRun: this.ackDryRun,
      reason: this.ackReason || 'ops'
    };
    this.postOps('Manual ACK', '/ops/workflow3/acks/manual', body);
  }

  repairTradeTypes(): void {
    const patch = this.parseJson(this.w2RepairPatch, 'W2 repair patch');
    if (!patch) {
      return;
    }
    const body = {
      patchType: this.w2RepairPatchType,
      patch,
      targetCode: this.w2RepairTargetCode || null,
      approval: null,
      dryRun: this.w2RepairDryRun,
      reason: this.w2RepairReason || 'ops'
    };
    this.postOps('W2 repair types', '/ops/workflow2/trade-types/repair', body);
  }

  repairTrades(): void {
    const patch = this.parseJson(this.w3RepairPatch, 'W3 repair patch');
    if (!patch) {
      return;
    }
    const body = {
      tradeIds: this.parseCsv(this.w3RepairTradeIds),
      patchType: this.w3RepairPatchType,
      patch,
      approval: null,
      dryRun: this.w3RepairDryRun,
      reason: this.w3RepairReason || 'ops'
    };
    this.postOps('W3 repair trades', '/ops/workflow3/trades/repair', body);
  }

  loadArtifacts(): void {
    const fileId = this.resolveFileId(this.artifactFileId);
    if (!fileId) {
      this.recordOps('List artifacts', false, 'File ID required');
      return;
    }
    let params = new HttpParams();
    if (this.artifactStage) {
      params = params.set('stage', this.artifactStage);
    }
    this.http.get<any[]>(`/ops/${this.artifactWorkflow}/files/${fileId}/artifacts`, { params }).subscribe({
      next: data => {
        this.artifacts = data || [];
        this.artifactStatus = `Loaded ${this.artifacts.length} artifacts`;
        this.recordOps('List artifacts', true, this.artifactStatus);
      },
      error: err => this.recordOps('List artifacts', false, this.extractError(err))
    });
  }

  downloadArtifactByStage(): void {
    const fileId = this.resolveFileId(this.artifactFileId);
    if (!fileId) {
      this.recordOps('Download artifact', false, 'File ID required');
      return;
    }
    if (!this.artifactStage) {
      this.recordOps('Download artifact', false, 'Stage required');
      return;
    }
    this.downloadArtifact({
      stage: this.artifactStage,
      attempt: this.artifactAttempt || null,
      id: 'stage'
    }, fileId);
  }

  downloadArtifact(artifact: any, fileIdOverride?: number): void {
    const fileId = fileIdOverride || this.resolveFileId(this.artifactFileId);
    if (!fileId) {
      this.recordOps('Download artifact', false, 'File ID required');
      return;
    }
    let params = new HttpParams().set('stage', artifact.stage);
    if (artifact.attempt) {
      params = params.set('attempt', String(artifact.attempt));
    }
    this.http.get(`/ops/${this.artifactWorkflow}/files/${fileId}/artifacts/download`, {
      params,
      responseType: 'blob'
    }).subscribe({
      next: blob => {
        this.artifactStatus = `Downloaded ${blob.size} bytes from ${artifact.stage}`;
        this.recordOps('Download artifact', true, this.artifactStatus);
      },
      error: err => this.recordOps('Download artifact', false, this.extractError(err))
    });
  }

  loadAudit(): void {
    let params = new HttpParams();
    if (this.auditFileId) {
      params = params.set('fileId', String(this.auditFileId));
    }
    if (this.auditAction) {
      params = params.set('action', this.auditAction);
    }
    if (this.auditCorrelationId) {
      params = params.set('correlationId', this.auditCorrelationId);
    }
    if (this.auditLimit) {
      params = params.set('limit', String(this.auditLimit));
    }
    this.http.get<any[]>('/ops/audit', { params }).subscribe({
      next: data => {
        this.audits = data || [];
        this.recordOps('Audit search', true, `Loaded ${this.audits.length} audit entries`);
      },
      error: err => this.recordOps('Audit search', false, this.extractError(err))
    });
  }

  private postOps(action: string, url: string, body: any): void {
    this.http.post<any>(url, body).subscribe({
      next: response => {
        const message = response?.message || response?.action || 'ok';
        this.recordOps(action, true, message);
        this.refresh();
        if (this.opsFileId) {
          this.loadFileDetails();
        }
      },
      error: err => this.recordOps(action, false, this.extractError(err))
    });
  }

  private recordOps(action: string, ok: boolean, message: string): void {
    this.opsLog = [{ action, ok, message, at: new Date() }, ...this.opsLog].slice(0, 8);
  }

  private extractError(err: any): string {
    if (!err) {
      return 'Unknown error';
    }
    if (err.error && err.error.message) {
      return err.error.message;
    }
    return err.message || 'Request failed';
  }

  private parseCsv(value: string): string[] {
    if (!value) {
      return [];
    }
    return value.split(',').map(item => item.trim()).filter(item => item.length > 0);
  }

  private parseJson(value: string, label: string): any | null {
    if (!value) {
      this.recordOps(label, false, 'Patch JSON required');
      return null;
    }
    try {
      return JSON.parse(value);
    } catch (error) {
      this.recordOps(label, false, 'Invalid JSON');
      return null;
    }
  }

  private resolveFileId(value?: number): number | null {
    return value || this.opsFileId || null;
  }

  private tradeWorkflow(trade: any): string {
    const file = this.files.find((f: any) => f.id === trade.fileId);
    return file ? file.workflow : 'unknown';
  }
}
