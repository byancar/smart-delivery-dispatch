import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import App from './App';

describe('driver mobile simulator', () => {
  it('shows a pending offer and simulated data in the phone view', () => {
    render(<App />);

    expect(
      screen.getByRole('main', { name: /driver phone simulator/i }),
    ).toBeInTheDocument();
    expect(screen.getByText('Simulated data')).toBeInTheDocument();
    expect(
      screen.getByRole('heading', { level: 2, name: 'Cantina da Praça' }),
    ).toBeInTheDocument();
    expect(
      screen.getByRole('switch', { name: /offer availability/i }),
    ).toHaveAttribute('aria-checked', 'true');
    expect(
      screen.getByRole('timer', { name: /time left to accept the offer/i }),
    ).toHaveTextContent('00:20');
    expect(screen.getByRole('button', { name: /accept offer/i })).toBeInTheDocument();
  });

  it('accepts the offer and completes the simulated delivery', async () => {
    const user = userEvent.setup();
    render(<App />);

    await user.click(screen.getByRole('button', { name: /accept offer/i }));

    expect(
      screen.getByRole('heading', { level: 2, name: /delivery in progress/i }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /accept offer/i })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /confirm pickup/i }));
    expect(
      screen.getByRole('heading', { level: 2, name: /on the way to the drop-off/i }),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /complete delivery/i }));
    expect(
      screen.getByRole('heading', { level: 2, name: /delivery completed/i }),
    ).toBeInTheDocument();
    expect(screen.getByText(/to your earnings today/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /new demo offer/i }));
    expect(screen.getByRole('button', { name: /accept offer/i })).toBeInTheDocument();
  });

  it('declines the offer and lets the driver simulate another', async () => {
    const user = userEvent.setup();
    render(<App />);

    await user.click(screen.getByRole('button', { name: /decline offer/i }));

    expect(
      screen.getByRole('heading', { level: 2, name: /offer declined/i }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /accept offer/i })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /simulate another offer/i }));
    expect(screen.getByRole('button', { name: /accept offer/i })).toBeInTheDocument();
  });

  it('pauses the offer while offline and resumes it when back online', async () => {
    const user = userEvent.setup();
    render(<App />);
    const availability = screen.getByRole('switch', {
      name: /offer availability/i,
    });

    await user.click(availability);

    expect(availability).toHaveAttribute('aria-checked', 'false');
    expect(
      screen.getByRole('heading', { level: 2, name: /you are offline/i }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /accept offer/i })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /go online/i }));
    expect(screen.getByRole('button', { name: /accept offer/i })).toBeInTheDocument();
  });

  it('expires the offer when the countdown reaches zero', async () => {
    vi.useFakeTimers();
    render(<App />);

    for (let second = 0; second < 20; second += 1) {
      await act(async () => {
        await vi.advanceTimersByTimeAsync(1_000);
      });
    }

    expect(
      screen.getByRole('heading', { level: 2, name: /offer expired/i }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /accept offer/i })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /simulate another offer/i })).toBeInTheDocument();
  });

  it('navigates between the prototype tabs', async () => {
    const user = userEvent.setup();
    render(<App />);

    await user.click(screen.getByRole('button', { name: 'Offers' }));
    expect(screen.getByRole('heading', { level: 1, name: /today’s offers/i })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Earnings' }));
    expect(
      screen.getByRole('heading', { level: 1, name: /today’s earnings/i }),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Profile' }));
    expect(screen.getByRole('heading', { level: 1, name: /your profile/i })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Home' }));
    expect(screen.getByRole('heading', { level: 1, name: /hi, ana/i })).toBeInTheDocument();
  });
});
