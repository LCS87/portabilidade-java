import { Component, OnDestroy, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { BffService, BatchStatus } from '../../core/bff.service';

/** Tela de upload de lote: submit + progresso por polling + download do resultado. */
@Component({
  selector: 'app-lote',
  standalone: true,
  imports: [CommonModule],
  template: `
    <h2>Processar lote (CSV / XLSX)</h2>
    <input type="file" accept=".csv,.xlsx" (change)="onArquivo($event)" [disabled]="enviando()" />
    @if (erro()) { <p class="error">{{ erro() }}</p> }
    @if (jobId()) {
      <div class="status">
        <p><strong>Job:</strong> {{ jobId() }}</p>
        <p><strong>Status:</strong> {{ status()?.status ?? '—' }}</p>
        @if (status()?.erro) { <p class="error">{{ status()?.erro }}</p> }
        @if (total > 0) {
          <progress [value]="processados" [max]="total"></progress>
          <p>{{ processados }} / {{ total }} linhas · erros: {{ erros }}</p>
        } @else {
          <p>{{ processados }} linhas processadas</p>
        }
        @if (concluido()) {
          <a class="download" [href]="urlResultado()">⬇ Baixar resultado (CSV)</a>
          <button class="secondary" (click)="remover()" [disabled]="removendo()">
            {{ removendo() ? 'Removendo…' : 'Remover job' }}
          </button>
        }
      </div>
    }
  `,
  styles: [
    `
      progress { width: 100%; height: 1rem; }
      .status { margin-top: 1rem; padding: 1rem; background: #f8fafc; border-radius: 8px; }
      .download {
        display: inline-block; margin-top: 0.5rem; padding: 0.5rem 1rem;
        background: #16a34a; color: #fff; border-radius: 6px; text-decoration: none;
      }
      button.secondary {
        margin-left: 0.5rem; padding: 0.5rem 1rem; border: none; border-radius: 6px;
        background: #64748b; color: #fff; cursor: pointer;
      }
      button:disabled { opacity: 0.5; cursor: not-allowed; }
      .error { color: #b91c1c; }
    `,
  ],
})
export class LoteComponent implements OnDestroy {
  private readonly bff = inject(BffService);

  readonly jobId = signal<string | null>(null);
  readonly status = signal<BatchStatus | null>(null);
  readonly enviando = signal(false);
  readonly concluido = signal(false);
  readonly removendo = signal(false);
  readonly erro = signal<string | null>(null);

  get processados(): number { return this.status()?.processados ?? 0; }
  get total(): number { return this.status()?.total ?? 0; }
  get erros(): number { return this.status()?.erros ?? 0; }

  private timer?: ReturnType<typeof setInterval>;

  onArquivo(event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) return;
    this.erro.set(null);
    this.concluido.set(false);
    this.status.set(null);
    this.enviando.set(true);
    this.bff.enviarLote(file).subscribe({
      next: (r) => {
        this.enviando.set(false);
        this.jobId.set(r.jobId);
        this.status.set({
          jobId: r.jobId,
          status: r.status,
          processados: 0,
          total: 0,
          erros: 0,
          progressoPct: 0,
          erro: null,
        });
        this.iniciarPolling(r.jobId);
      },
      error: (e) => {
        this.enviando.set(false);
        this.erro.set(e?.error?.detail ?? e?.message ?? 'Falha ao enviar o arquivo.');
      },
    });
  }

  /** Polling a cada 2s (alternativa simples ao SSE — funciona atrás de proxies). */
  private iniciarPolling(id: string): void {
    this.pararPolling();
    this.consultarStatus(id);
    this.timer = setInterval(() => this.consultarStatus(id), 2000);
  }

  private consultarStatus(id: string): void {
    this.bff.statusLote(id).subscribe({
      next: (s) => {
        this.status.set(s);
        const status = String(s.status).toUpperCase();
        const done = ['COMPLETED', 'FAILED', 'DONE', 'CONCLUIDO'].includes(status);
        if (done) {
          this.concluido.set(status !== 'FAILED');
          this.pararPolling();
        }
      },
      error: (e) => {
        this.erro.set(e?.error?.detail ?? e?.message ?? 'Falha ao consultar o status do lote.');
        this.pararPolling();
      },
    });
  }

  urlResultado(): string {
    return this.bff.urlResultadoLote(this.jobId()!);
  }

  remover(): void {
    const id = this.jobId();
    if (!id) return;
    this.removendo.set(true);
    this.bff.removerLote(id).subscribe({
      next: () => {
        this.removendo.set(false);
        this.pararPolling();
        this.jobId.set(null);
        this.status.set(null);
        this.concluido.set(false);
      },
      error: (e) => {
        this.removendo.set(false);
        this.erro.set(e?.error?.detail ?? e?.message ?? 'Falha ao remover o job.');
      },
    });
  }

  private pararPolling(): void {
    if (this.timer) clearInterval(this.timer);
    this.timer = undefined;
  }

  ngOnDestroy(): void {
    this.pararPolling();
  }
}
