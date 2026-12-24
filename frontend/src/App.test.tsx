import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import App from './App';

describe('simulador mobile do entregador', () => {
  it('mostra o celular com oferta pendente e dados simulados', () => {
    render(<App />);

    expect(
      screen.getByRole('main', { name: /simulador de celular do entregador/i }),
    ).toBeInTheDocument();
    expect(screen.getByText('Dados simulados')).toBeInTheDocument();
    expect(
      screen.getByRole('heading', { level: 2, name: 'Cantina da Praça' }),
    ).toBeInTheDocument();
    expect(
      screen.getByRole('switch', { name: /disponibilidade para ofertas/i }),
    ).toHaveAttribute('aria-checked', 'true');
    expect(
      screen.getByRole('timer', { name: /tempo restante para aceitar a oferta/i }),
    ).toHaveTextContent('00:20');
    expect(screen.getByRole('button', { name: /aceitar oferta/i })).toBeInTheDocument();
  });

  it('aceita a oferta e avança a entrega localmente até a conclusão', async () => {
    const user = userEvent.setup();
    render(<App />);

    await user.click(screen.getByRole('button', { name: /aceitar oferta/i }));

    expect(
      screen.getByRole('heading', { level: 2, name: /entrega em andamento/i }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /aceitar oferta/i })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /confirmar retirada/i }));
    expect(
      screen.getByRole('heading', { level: 2, name: /a caminho do destino/i }),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /concluir entrega/i }));
    expect(
      screen.getByRole('heading', { level: 2, name: /entrega concluída/i }),
    ).toBeInTheDocument();
    expect(screen.getByText(/foram adicionados aos seus ganhos de hoje/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /nova oferta demo/i }));
    expect(screen.getByRole('button', { name: /aceitar oferta/i })).toBeInTheDocument();
  });

  it('recusa a oferta e permite simular uma nova', async () => {
    const user = userEvent.setup();
    render(<App />);

    await user.click(screen.getByRole('button', { name: /recusar oferta/i }));

    expect(
      screen.getByRole('heading', { level: 2, name: /oferta recusada/i }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /aceitar oferta/i })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /simular nova oferta/i }));
    expect(screen.getByRole('button', { name: /aceitar oferta/i })).toBeInTheDocument();
  });

  it('pausa a oferta quando fica offline e retoma ao voltar', async () => {
    const user = userEvent.setup();
    render(<App />);
    const availability = screen.getByRole('switch', {
      name: /disponibilidade para ofertas/i,
    });

    await user.click(availability);

    expect(availability).toHaveAttribute('aria-checked', 'false');
    expect(
      screen.getByRole('heading', { level: 2, name: /você está offline/i }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /aceitar oferta/i })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /ficar online/i }));
    expect(screen.getByRole('button', { name: /aceitar oferta/i })).toBeInTheDocument();
  });

  it('expira a oferta quando o contador chega a zero', async () => {
    vi.useFakeTimers();
    render(<App />);

    for (let second = 0; second < 20; second += 1) {
      await act(async () => {
        await vi.advanceTimersByTimeAsync(1_000);
      });
    }

    expect(
      screen.getByRole('heading', { level: 2, name: /oferta expirada/i }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /aceitar oferta/i })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /simular nova oferta/i })).toBeInTheDocument();
  });

  it('navega entre as abas do protótipo', async () => {
    const user = userEvent.setup();
    render(<App />);

    await user.click(screen.getByRole('button', { name: 'Ofertas' }));
    expect(screen.getByRole('heading', { level: 1, name: /ofertas de hoje/i })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Ganhos' }));
    expect(
      screen.getByRole('heading', { level: 1, name: /ganhos de hoje/i }),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Perfil' }));
    expect(screen.getByRole('heading', { level: 1, name: /seu perfil/i })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Início' }));
    expect(screen.getByRole('heading', { level: 1, name: /olá, ana/i })).toBeInTheDocument();
  });
});
