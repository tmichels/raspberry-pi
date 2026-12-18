import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { StrictMode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import RadioView from './RadioView';
import { RADIO_MESSAGES } from './radioMessages';
import { getAccessToken } from './auth';

vi.mock('./auth', () => ({
  getAccessToken: vi.fn(),
}));

function radioResponse(
  state: 'STOPPED' | 'LOADING' | 'PLAYING' = 'STOPPED',
  station: Record<string, unknown> | null = null,
  title: string | null = null,
) {
  return new Response(JSON.stringify({ state, station, title }), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  });
}

const station = {
  name: 'Radio <script>alert(1)</script>',
  favicon: 'https://radio.example/favicon.ico',
  country: 'Nederland',
  language: 'Nederlands, Engels',
  tags: 'jazz, news',
  codec: 'MP3',
  bitrate: 128,
  homepage: 'https://radio.example/',
  urlResolved: 'http://stream.radio.example/live.mp3',
};

beforeEach(() => {
  vi.mocked(getAccessToken).mockResolvedValue('radio-token');
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(radioResponse()));
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  vi.useRealTimers();
});

describe('RadioView', () => {
  it('fetches status exactly once in StrictMode and sends the authenticated request', async () => {
    const fetchMock = vi.mocked(fetch);
    render(
      <StrictMode>
        <RadioView onBack={vi.fn()} />
      </StrictMode>,
    );

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(fetchMock).toHaveBeenCalledWith('/radio/api/radio/status', {
      method: 'GET',
      headers: {
        Accept: 'application/json',
        Authorization: 'Bearer radio-token',
      },
      signal: expect.any(AbortSignal),
    });
    expect(document.activeElement).toBe(screen.getByRole('heading', { name: 'Radio' }));
  });

  it('renders station values as text, normalizes lists, and only links safe URLs', async () => {
    vi.mocked(fetch)
      .mockResolvedValueOnce(radioResponse())
      .mockResolvedValueOnce(radioResponse('PLAYING', {
        ...station,
        favicon: 'http://radio.example/favicon.ico',
        homepage: 'javascript:alert(1)',
      }, '<script>alert(1)</script>'));

    render(<RadioView onBack={vi.fn()} />);
    await waitFor(() => expect(vi.mocked(fetch)).toHaveBeenCalledTimes(1));
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.statusButton }));

    expect(await screen.findByText('Radio <script>alert(1)</script>')).toBeDefined();
    expect(screen.getByText('<script>alert(1)</script>')).toBeDefined();
    expect(screen.queryByRole('link')).toBeNull();
    expect(screen.queryByText('javascript:alert(1)')).toBeNull();
    expect(screen.getByText('http://stream.radio.example/live.mp3').closest('a')).toBeNull();
    expect(screen.queryByRole('img')).toBeNull();
    expect(screen.getByText('Nederlands, Engels')).toBeDefined();
    expect(screen.getByText('jazz, news')).toBeDefined();
    expect(screen.getByText('MP3 · 128 kbit/s')).toBeDefined();
    expect(screen.getByRole('heading', { name: 'Radio <script>alert(1)</script>' }).querySelector('script')).toBeNull();
  });

  it('sends Play without a body, disables actions while pending, and clears stale station data on failure', async () => {
    let finishPlay!: (response: Response) => void;
    vi.mocked(fetch)
      .mockResolvedValueOnce(radioResponse('PLAYING', station, 'Previous title'))
      .mockImplementationOnce(() => new Promise((resolve) => {
        finishPlay = resolve;
      }));

    render(<RadioView onBack={vi.fn()} />);
    await waitFor(() => expect(screen.getByText('Previous title')).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.newStationButton }));

    expect(screen.queryByText('Previous title')).toBeNull();
    expect(screen.getByRole('button', { name: RADIO_MESSAGES.playButton }).hasAttribute('disabled')).toBe(true);
    expect(screen.getByRole('button', { name: RADIO_MESSAGES.stopButton }).hasAttribute('disabled')).toBe(true);
    expect(screen.getByRole('button', { name: RADIO_MESSAGES.statusButton }).hasAttribute('disabled')).toBe(true);
    await waitFor(() => expect(vi.mocked(fetch)).toHaveBeenCalledTimes(2));
    expect(vi.mocked(fetch).mock.calls[1][0]).toBe('/radio/api/radio/play');
    const playRequest = vi.mocked(fetch).mock.calls[1][1];
    expect(playRequest?.method).toBe('POST');
    expect(Object.hasOwn(playRequest ?? {}, 'body')).toBe(false);

    finishPlay(new Response(JSON.stringify({ detail: 'Tijdslimiet bereikt' }), {
      status: 500,
      headers: { 'Content-Type': 'application/problem+json' },
    }));

    expect((await screen.findByRole('alert')).textContent).toBe('Tijdslimiet bereikt');
    expect(screen.getByRole('status').textContent).toBe(RADIO_MESSAGES.statusUnknown);
    expect(screen.queryByRole('article')).toBeNull();
  });

  it('stops without a follow-up status request', async () => {
    vi.mocked(fetch)
      .mockResolvedValueOnce(radioResponse('PLAYING', station, 'Live'))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));

    render(<RadioView onBack={vi.fn()} />);
    await waitFor(() => expect(screen.getByText('Live')).toBeDefined());
    const website = screen.getByRole('link', { name: 'https://radio.example/' });
    expect(website.getAttribute('href')).toBe('https://radio.example/');
    expect(website.getAttribute('target')).toBe('_blank');
    expect(website.getAttribute('rel')).toBe('noopener noreferrer');
    expect(screen.getByText('http://stream.radio.example/live.mp3').closest('a')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.stopButton }));

    await waitFor(() => expect(screen.getByRole('status').textContent).toBe(RADIO_MESSAGES.statusStopped));
    expect(screen.queryByRole('article')).toBeNull();
    expect(vi.mocked(fetch)).toHaveBeenCalledTimes(2);
  });

  it('aborts an in-flight request when leaving the screen', async () => {
    let finishPlay!: (response: Response) => void;
    vi.mocked(fetch)
      .mockResolvedValueOnce(radioResponse())
      .mockImplementationOnce(() => new Promise((resolve) => {
        finishPlay = resolve;
      }));

    const { unmount } = render(<RadioView onBack={vi.fn()} />);
    await waitFor(() => expect(vi.mocked(fetch)).toHaveBeenCalledTimes(1));
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.playButton }));
    await waitFor(() => expect(vi.mocked(fetch)).toHaveBeenCalledTimes(2));
    const signal = vi.mocked(fetch).mock.calls[1][1]?.signal;

    unmount();
    expect(signal?.aborted).toBe(true);
    finishPlay(radioResponse('PLAYING', station, 'Late response'));
    await Promise.resolve();
  });
});
