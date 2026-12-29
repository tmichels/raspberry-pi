import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import App from './App';
import { getAccessToken, logout } from './auth';
import { JOURNAL_LOG_MESSAGES } from './journalLogMessages';
import { RADIO_MESSAGES } from './radioMessages';

vi.mock('./auth', () => ({
  getUsername: () => 'donna-user',
  getAccessToken: vi.fn().mockResolvedValue('mock-token'),
  logout: vi.fn().mockResolvedValue(undefined),
}));

beforeEach(() => {
  vi.stubGlobal(
    'fetch',
    vi.fn().mockImplementation(async () =>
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
  it('shows the signed-in user, navigation links, log buttons, and logout action', () => {
    render(<App />);

    expect(screen.queryByRole('heading', { name: 'Raspberry Pi bediening' })).toBeNull();
    expect(screen.getByText('Ingelogd als donna-user.')).toBeDefined();
    expect(screen.getByRole('link', { name: 'Stream' }).getAttribute('href')).toBe('/stream');
    expect(screen.getByRole('link', { name: 'Denon' }).getAttribute('href')).toBe('/denon');
    expect(screen.getByRole('button', { name: 'Uitloggen' })).toBeDefined();
    expect(within(screen.getByRole('region', { name: 'Muziek' })).getAllByRole('link')).toHaveLength(2);
    const system = within(screen.getByRole('region', { name: 'Systeem' }));
    expect(system.getByRole('link', { name: 'GitLab' }).getAttribute('href')).toBe('https://thomasmichels.nl/gitlab/thomas/raspberry-pi');
    expect(system.getByRole('button', { name: 'TomTom Sync Log' })).toBeDefined();
    expect(system.getByRole('button', { name: 'CD-Rip Log' })).toBeDefined();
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

  it.each([
    { button: 'TomTom Sync Log', title: 'Button-listener logs', endpoint: '/api/commands/journal/button-listener' },
    { button: 'CD-Rip Log', title: 'CD-Rip Log', endpoint: '/api/commands/journal/cd-rip' },
  ])('opens $button, streams the right journal and restores focus on back', async ({ button, title, endpoint }) => {
    const pushStateSpy = vi.spyOn(window.history, 'pushState');
    const backSpy = vi.spyOn(window.history, 'back');
    backSpy.mockImplementation(() => undefined);
    const startUrl = window.location.href;

    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: button }));

    expect(pushStateSpy).toHaveBeenCalledTimes(1);
    expect(pushStateSpy.mock.calls[0][2]).toBe(startUrl);
    expect(screen.queryByRole('button', { name: 'Uitloggen' })).toBeNull();

    const logTitle = screen.getByRole('heading', { name: title });
    expect(document.activeElement).toBe(logTitle);
    await waitFor(() => {
      expect(fetch).toHaveBeenCalledExactlyOnceWith(endpoint, expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer mock-token' }),
      }));
    });
    const signal = vi.mocked(fetch).mock.calls[0][1]?.signal;

    fireEvent.click(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.backButton }));
    expect(backSpy).toHaveBeenCalledTimes(1);
    fireEvent(window, new PopStateEvent('popstate'));

    expect(document.activeElement).toBe(screen.getByRole('button', { name: button }));
    expect(signal?.aborted).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: button }));
    expect(screen.getByRole('heading', { name: title })).toBeDefined();

    fireEvent(window, new PopStateEvent('popstate'));
    expect(screen.queryByRole('heading', { name: title })).toBeNull();
    expect(document.activeElement).toBe(screen.getByRole('button', { name: button }));
  });

  it('opens Radio as an in-app history view and restores focus after browser back', async () => {
    vi.mocked(fetch).mockImplementation(async (input) =>
      new Response(JSON.stringify(input === '/radio/api/radio/stations'
        ? []
        : { state: 'STOPPED', station: null, title: null }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    );
    const pushStateSpy = vi.spyOn(window.history, 'pushState');
    const backSpy = vi.spyOn(window.history, 'back');
    backSpy.mockImplementation(() => undefined);
    const startUrl = window.location.href;
    const initialTokenCalls = vi.mocked(getAccessToken).mock.calls.length;

    render(<App />);
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.openButton }));

    expect(pushStateSpy).toHaveBeenCalledTimes(1);
    expect(pushStateSpy.mock.calls[0][2]).toBe(startUrl);
    const title = screen.getByRole('heading', { name: RADIO_MESSAGES.title });
    expect(document.activeElement).toBe(title);
    await waitFor(() => expect(getAccessToken).toHaveBeenCalledTimes(initialTokenCalls + 2));

    fireEvent(window, new PopStateEvent('popstate'));
    await waitFor(() => {
      expect(screen.getByRole('button', { name: RADIO_MESSAGES.openButton })).toBeDefined();
    });
    expect(document.activeElement).toBe(screen.getByRole('button', { name: RADIO_MESSAGES.openButton }));
    expect(screen.queryByRole('heading', { name: RADIO_MESSAGES.title })).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.openButton }));
    await waitFor(() => expect(getAccessToken).toHaveBeenCalledTimes(initialTokenCalls + 4));
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.backButton }));
    expect(backSpy).toHaveBeenCalledTimes(1);
    fireEvent(window, new PopStateEvent('popstate'));
    await waitFor(() => {
      expect(document.activeElement).toBe(screen.getByRole('button', { name: RADIO_MESSAGES.openButton }));
    });
    expect(pushStateSpy).toHaveBeenCalledTimes(2);
  });
});
