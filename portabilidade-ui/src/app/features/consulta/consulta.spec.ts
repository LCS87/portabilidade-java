import { Component, OnInit } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting, HttpTestingController } from '@angular/common/http/testing';
import { ConsultaComponent } from './consulta';
import { ConsultaStore } from '../../core/consulta-store';

/** Wrapper que dispara consultar() automaticamente com entrada pré-definida. */
@Component({ selector: 'x', template: '' })
class Wrapper extends ConsultaComponent implements OnInit {
  ngOnInit(): void {
    this.entrada = '+5511999999999, +5521988887777';
    this.consultar();
  }
}

describe('ConsultaComponent', () => {
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    httpMock = TestBed.inject(HttpTestingController);
  });

  it('parseia múltiplos números separados por vírgula e compartilha resumo em memória', async () => {
    const fixture = TestBed.createComponent(Wrapper);
    const comp = fixture.componentInstance;
    fixture.detectChanges();

    const req = httpMock.expectOne((u) => u.url.endsWith('/consulta'));
    expect(req.request.body.numeros).toEqual(['+5511999999999', '+5521988887777']);
    req.flush({
      total: 2,
      encontradas: 1,
      itens: [
        { numero: '(11) *****-9999', canonical: '(11) *****-9999', operadora: 'CLARO', fonte: 'RN0', mascarado: '(11) *****-9999', encontrada: true },
        { numero: '(21) *****-7777', canonical: '(21) *****-7777', operadora: null, fonte: null, mascarado: '(21) *****-7777', encontrada: false },
      ],
    });
    await fixture.whenStable();

    expect(comp.result()).toEqual({ total: 2, encontradas: 1 });
    expect(comp.itens().length).toBe(2);
    const store = TestBed.inject(ConsultaStore);
    expect(store.ultimos().length).toBe(2);
    expect(store.ultimos()[0].operadora).toBe('CLARO');
    expect(localStorage.getItem('ultima-consulta')).toBeNull();
  });

  it('valida entrada vazia sem chamar o BFF', async () => {
    const fixture = TestBed.createComponent(ConsultaComponent);
    const comp = fixture.componentInstance;
    fixture.detectChanges();
    comp.consultar();
    expect(comp.erro()).toBe('Informe ao menos um número.');
  });
});
