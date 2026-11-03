import { Injectable, signal } from '@angular/core';

export interface ResumoConsulta {
  operadora: string | null;
  fonte: string | null;
}

/**
 * Estado em memória da última consulta da sessão.
 *
 * Não usamos localStorage: telefone é dado pessoal e não deve ficar
 * persistido no navegador (LGPD). O dashboard consome apenas operadora/fonte.
 */
@Injectable({ providedIn: 'root' })
export class ConsultaStore {
  private readonly _ultimos = signal<ResumoConsulta[]>([]);
  readonly ultimos = this._ultimos.asReadonly();

  registrar(itens: { operadora: string | null; fonte: string | null }[]): void {
    this._ultimos.set(itens.map((i) => ({ operadora: i.operadora, fonte: i.fonte })));
  }

  limpar(): void {
    this._ultimos.set([]);
  }
}
