import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import App from './App';
import { getAccessToken, logout } from './auth';
import { JOURNAL_LOG_MESSAGES } from './journalLogMessages';

vi.mock('./auth', () => ({
  getUsername: () => 'donna-user',
  getAccessToken: vi.fn().mockResolvedValue('mock-token'),
  logout: vi.fn().mockResolvedValue(undefined),
}));

beforeEach(() => {
  vi.stubGlobal(
    'fetch',
    vi.fn().mockResolvedValue(
      new Response(new ReadableStream(), {
        status: 200,
        headers: { 'Content-Type': 'text/event-stream' },
      }),
    ),
  );
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('Raspberry Pi bediening', () => {
  it('shows the signed-in user, navigation links, TomTom Sync Log button, and logout action', () => {
    render(<App />);

    expect(screen.queryByRole('heading', { name: 'Raspberry Pi bediening' })).toBeNull();
    expect(screen.getByText('Ingelogd als donna-user.')).toBeDefined();
    expect(screen.getByRole('link', { name: 'Stream' }).getAttribute('href')).toBe('/stream');
    expect(screen.getByRole('link', { name: 'Denon' }).getAttribute('href')).toBe('/denon');
    expect(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.openButton })).toBeDefined();
    expect(screen.getByRole('button', { name: 'Uitloggen' })).toBeDefined();
    expect(within(screen.getByRole('region', { name: 'Muziek' })).getAllByRole('link')).toHaveLength(2);
    expect(within(screen.getByRole('region', { name: 'Systeem' })).getByRole('button', {
      name: JOURNAL_LOG_MESSAGES.openButton,
    })).toBeDefined();
    const account = within(screen.getByRole('region', { name: 'Account' }));
    expect(account.getByText('Ingelogd als donna-user.')).toBeDefined();
    expect(account.getByRole('button', { name: 'Uitloggen' })).toBeDefined();
    expect(screen.queryByRole('button', { name: 'Muziek ophalen' })).toBeNull();
    expect(screen.getByRole('status').textContent).toBe('');
  });

  it('logs out through Keycloak', async () => {
    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: 'Uitloggen' }));

    await waitFor(() => expect(logout).toHaveBeenCalledTimes(1));
  });

  it('shows logout failures', async () => {
    vi.mocked(logout).mockRejectedValueOnce(new Error('Keycloak niet bereikbaar'));
    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: 'Uitloggen' }));

    await waitFor(() => {
      expect(screen.getByRole('status').textContent).toBe('Uitloggen mislukt: Keycloak niet bereikbaar');
    });
  });

  it('opens log screen with pushState, focuses title, and restores focus on Terug and popstate', async () => {
    const pushStateSpy = vi.spyOn(window.history, 'pushState');
    const backSpy = vi.spyOn(window.history, 'back');
    const startUrl = window.location.href;

    render(<App />);
    const openBtn = screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.openButton });
    fireEvent.click(openBtn);

    expect(pushStateSpy).toHaveBeenCalledTimes(1);
    expect(pushStateSpy.mock.calls[0][2]).toBe(startUrl);
    expect(screen.queryByRole('button', { name: 'Uitloggen' })).toBeNull();

    const logTitle = screen.getByRole('heading', { name: JOURNAL_LOG_MESSAGES.title });
    expect(document.activeElement).toBe(logTitle);
    await waitFor(() => expect(getAccessToken).toHaveBeenCalledTimes(1));

    // Clicking Terug uses history.back() and restores focus on TomTom Sync Log
    fireEvent.click(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.backButton }));
    expect(backSpy).toHaveBeenCalledTimes(1);

    await waitFor(() => {
      expect(screen.queryByRole('heading', { name: 'Raspberry Pi bediening' })).toBeNull();
    });
    expect(document.activeElement).toBe(
      screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.openButton }),
    );

    // Reopen and close via browser popstate
    fireEvent.click(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.openButton }));
    expect(screen.getByRole('heading', { name: JOURNAL_LOG_MESSAGES.title })).toBeDefined();

    fireEvent(window, new PopStateEvent('popstate'));
    await waitFor(() => {
      expect(screen.queryByRole('heading', { name: 'Raspberry Pi bediening' })).toBeNull();
    });
    expect(document.activeElement).toBe(
      screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.openButton }),
    );
  });
});
