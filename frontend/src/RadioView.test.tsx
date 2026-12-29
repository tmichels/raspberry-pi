import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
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
  streamUrl: string | null = null,
) {
  return new Response(JSON.stringify({ state, station, title, streamUrl }), {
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

const presets = [
  { name: 'NPO Radio 1', url: 'https://icecast.omroep.nl/radio1-bb-mp3' },
  { name: 'NPO Radio 2', url: 'https://icecast.omroep.nl/radio2-bb-mp3' },
];
const radioFetch = vi.fn<typeof fetch>();
const stationsFetch = vi.fn<typeof fetch>();

beforeEach(() => {
  vi.mocked(getAccessToken).mockResolvedValue('radio-token');
  radioFetch.mockReset().mockImplementation(async () => radioResponse());
  stationsFetch.mockReset().mockImplementation(async () => new Response(JSON.stringify(presets)));
  vi.stubGlobal('fetch', vi.fn<typeof fetch>((input, init) =>
    input === '/radio/api/radio/stations' ? stationsFetch(input, init) : radioFetch(input, init),
  ));
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  vi.useRealTimers();
});

describe('RadioView', () => {
  it('fetches status and stations exactly once in StrictMode with authentication', async () => {
    render(
      <StrictMode>
        <RadioView onBack={vi.fn()} />
      </StrictMode>,
    );

    await screen.findByRole('button', { name: 'NPO Radio 1' });
    expect(radioFetch).toHaveBeenCalledTimes(1);
    expect(stationsFetch).toHaveBeenCalledTimes(1);
    expect(radioFetch).toHaveBeenCalledWith('/radio/api/radio/status', {
      method: 'GET',
      headers: {
        Accept: 'application/json',
        Authorization: 'Bearer radio-token',
      },
      signal: expect.any(AbortSignal),
    });
    expect(stationsFetch).toHaveBeenCalledWith('/radio/api/radio/stations', {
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
    radioFetch
      .mockResolvedValueOnce(radioResponse())
      .mockResolvedValueOnce(radioResponse('PLAYING', {
        ...station,
        favicon: 'http://radio.example/favicon.ico',
        homepage: 'javascript:alert(1)',
      }, '<script>alert(1)</script>'));

    render(<RadioView onBack={vi.fn()} />);
    await waitFor(() => expect(radioFetch).toHaveBeenCalledTimes(1));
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

  it('places the random station button under Radiostations with presets grouped in a separate row below', async () => {
    render(<RadioView onBack={vi.fn()} />);
    const region = screen.getByRole('region', { name: RADIO_MESSAGES.stationsTitle });
    const randomButton = within(region).getByRole('button', { name: 'Willekeurig' });
    const firstPreset = await within(region).findByRole('button', { name: presets[0].name });
    const secondPreset = within(region).getByRole('button', { name: presets[1].name });
    const presetRow = firstPreset.parentElement;

    expect(randomButton.parentElement).toBe(region);
    expect(presetRow).not.toBe(region);
    expect(presetRow?.parentElement).toBe(region);
    expect(secondPreset.parentElement).toBe(presetRow);
    expect(randomButton.nextElementSibling).toBe(presetRow);
    expect(screen.getByRole('heading', { name: RADIO_MESSAGES.title }).closest('header')?.contains(randomButton)).toBe(false);
  });

  it('sends Play without a body, disables actions while pending, and clears stale station data on failure', async () => {
    let finishPlay!: (response: Response) => void;
    radioFetch
      .mockResolvedValueOnce(radioResponse('PLAYING', station, 'Previous title'))
      .mockImplementationOnce(() => new Promise((resolve) => {
        finishPlay = resolve;
      }));

    render(<RadioView onBack={vi.fn()} />);
    await waitFor(() => expect(screen.getByText('Previous title')).toBeDefined());
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.playButton }));

    expect(screen.queryByText('Previous title')).toBeNull();
    expect(screen.getByRole('button', { name: RADIO_MESSAGES.playButton }).hasAttribute('disabled')).toBe(true);
    expect(screen.getByRole('button', { name: RADIO_MESSAGES.stopButton }).hasAttribute('disabled')).toBe(true);
    expect(screen.getByRole('button', { name: RADIO_MESSAGES.statusButton }).hasAttribute('disabled')).toBe(true);
    await waitFor(() => expect(radioFetch).toHaveBeenCalledTimes(2));
    expect(radioFetch.mock.calls[1][0]).toBe('/radio/api/radio/play');
    const playRequest = radioFetch.mock.calls[1][1];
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
    radioFetch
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
    expect(radioFetch).toHaveBeenCalledTimes(2);
  });

  it('aborts an in-flight request when leaving the screen', async () => {
    let finishPlay!: (response: Response) => void;
    radioFetch
      .mockResolvedValueOnce(radioResponse())
      .mockImplementationOnce(() => new Promise((resolve) => {
        finishPlay = resolve;
      }));

    const { unmount } = render(<RadioView onBack={vi.fn()} />);
    await waitFor(() => expect(radioFetch).toHaveBeenCalledTimes(1));
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.playButton }));
    await waitFor(() => expect(radioFetch).toHaveBeenCalledTimes(2));
    const signal = radioFetch.mock.calls[1][1]?.signal;

    unmount();
    expect(signal?.aborted).toBe(true);
    finishPlay(radioResponse('PLAYING', station, 'Late response'));
    await Promise.resolve();
  });

  it.each(presets)('plays the URL belonging to $name and accepts a status without station details', async (preset) => {
    let finishPlay!: (response: Response) => void;
    radioFetch
      .mockResolvedValueOnce(radioResponse('PLAYING', station, 'Previous title'))
      .mockImplementationOnce(() => new Promise((resolve) => {
        finishPlay = resolve;
      }));

    render(<RadioView onBack={vi.fn()} />);
    const button = await screen.findByRole('button', { name: preset.name });
    await screen.findByText('Previous title');
    fireEvent.click(button);
    fireEvent.click(button);

    expect(screen.queryByText('Previous title')).toBeNull();
    for (const item of presets) {
      expect(screen.getByRole('button', { name: item.name }).hasAttribute('disabled')).toBe(true);
    }
    expect(screen.getByRole('button', { name: RADIO_MESSAGES.playButton }).hasAttribute('disabled')).toBe(true);
    expect(screen.getByRole('status').textContent).toContain(RADIO_MESSAGES.statusStationLoading);
    await waitFor(() => expect(radioFetch).toHaveBeenCalledTimes(2));
    expect(radioFetch).toHaveBeenLastCalledWith('/radio/api/radio/play-url', {
      method: 'POST',
      headers: {
        Accept: 'application/json',
        Authorization: 'Bearer radio-token',
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ url: preset.url }),
      signal: expect.any(AbortSignal),
    });

    finishPlay(radioResponse('PLAYING', null, 'Configured stream title', preset.url));

    await waitFor(() => expect(screen.getByRole('status').textContent).toBe(RADIO_MESSAGES.statusPlaying));
    expect(screen.getByRole('heading', { name: preset.name })).toBeDefined();
    expect(screen.getByText('Configured stream title')).toBeDefined();
    expect(screen.getByText(preset.url)).toBeDefined();
    expect(screen.queryByText('Nederland')).toBeNull();
    expect(screen.queryByText('MP3 · 128 kbit/s')).toBeNull();
    expect(screen.getByRole('button', { name: preset.name }).hasAttribute('disabled')).toBe(false);
    expect(screen.getByRole('button', { name: RADIO_MESSAGES.stopButton }).hasAttribute('disabled')).toBe(false);
  });

  it('restores configured station details from status, refreshes the title, and clears them on stop', async () => {
    const preset = presets[1];
    radioFetch
      .mockResolvedValueOnce(radioResponse('PLAYING', null, 'Initial title', preset.url))
      .mockResolvedValueOnce(radioResponse('PLAYING', null, 'Updated title', preset.url))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));

    render(<RadioView onBack={vi.fn()} />);

    expect(await screen.findByRole('heading', { name: preset.name })).toBeDefined();
    expect(screen.getByText('Initial title')).toBeDefined();
    expect(screen.getByText(preset.url)).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.statusButton }));

    expect(await screen.findByText('Updated title')).toBeDefined();
    expect(screen.queryByText('Initial title')).toBeNull();
    expect(screen.getByRole('heading', { name: preset.name })).toBeDefined();
    fireEvent.click(screen.getByRole('button', { name: RADIO_MESSAGES.stopButton }));

    await waitFor(() => expect(screen.queryByRole('article')).toBeNull());
    expect(screen.queryByText(preset.url)).toBeNull();
    expect(screen.getByRole('button', { name: preset.name })).toBeDefined();
  });

  it('shows stream details before the station list arrives and resolves the configured name afterwards', async () => {
    let finishStations!: (response: Response) => void;
    const preset = presets[0];
    radioFetch.mockResolvedValueOnce(radioResponse('PLAYING', null, null, preset.url));
    stationsFetch.mockImplementationOnce(() => new Promise((resolve) => {
      finishStations = resolve;
    }));

    render(<RadioView onBack={vi.fn()} />);

    expect(await screen.findByText(preset.url)).toBeDefined();
    expect(screen.getByText(RADIO_MESSAGES.noTitle)).toBeDefined();
    expect(screen.queryByRole('heading', { name: preset.name })).toBeNull();
    finishStations(new Response(JSON.stringify(presets)));

    expect(await screen.findByRole('heading', { name: preset.name })).toBeDefined();
  });

  it('shows the title and URL of an unconfigured stream without inventing station information', async () => {
    const url = 'https://other.example/live';
    radioFetch.mockResolvedValueOnce(radioResponse('PLAYING', null, 'Other title', url));

    render(<RadioView onBack={vi.fn()} />);

    expect(await screen.findByText('Other title')).toBeDefined();
    expect(screen.getByText(url)).toBeDefined();
    expect(screen.getByRole('article').querySelector('h2')).toBeNull();
    expect(screen.queryByText(RADIO_MESSAGES.countryLabel)).toBeNull();
  });

  it('shows a direct playback failure and re-enables station buttons', async () => {
    radioFetch
      .mockResolvedValueOnce(radioResponse('PLAYING', null, 'Previous stream title', presets[1].url))
      .mockResolvedValueOnce(new Response(JSON.stringify({ detail: 'De stream kon niet worden afgespeeld.' }), {
        status: 500,
        headers: { 'Content-Type': 'application/problem+json' },
      }));

    render(<RadioView onBack={vi.fn()} />);
    const button = await screen.findByRole('button', { name: 'NPO Radio 1' });
    await screen.findByText('Previous stream title');
    fireEvent.click(button);

    expect((await screen.findByRole('alert')).textContent).toBe('De stream kon niet worden afgespeeld.');
    expect(button.hasAttribute('disabled')).toBe(false);
    expect(screen.getByRole('status').textContent).toBe(RADIO_MESSAGES.statusUnknown);
    expect(screen.queryByRole('article')).toBeNull();
    expect(screen.queryByText(presets[1].url)).toBeNull();
  });

  it('rejects a malformed stream URL in the status response', async () => {
    radioFetch.mockResolvedValueOnce(new Response(JSON.stringify({
      state: 'PLAYING', station: null, title: 'Title', streamUrl: 123,
    })));

    render(<RadioView onBack={vi.fn()} />);

    expect((await screen.findByRole('alert')).textContent).toBe(RADIO_MESSAGES.errorUnexpectedResponse);
    expect(screen.queryByRole('article')).toBeNull();
  });

  it('shows an empty station list without hiding the existing controls', async () => {
    stationsFetch.mockResolvedValueOnce(new Response('[]'));

    render(<RadioView onBack={vi.fn()} />);

    expect(await screen.findByText(RADIO_MESSAGES.stationsEmpty)).toBeDefined();
    expect(screen.getByRole('button', { name: RADIO_MESSAGES.playButton })).toBeDefined();
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it.each([
    { response: () => new Response(null, { status: 401 }), message: RADIO_MESSAGES.errorSessionExpired },
    { response: () => new Response(null, { status: 500 }), message: RADIO_MESSAGES.errorHttpStatus(500) },
    { response: () => new Response('[{"name":"Broken"}]'), message: RADIO_MESSAGES.errorUnexpectedResponse },
    { response: () => new Response('not json'), message: RADIO_MESSAGES.errorUnexpectedResponse },
  ])('reports a station list error without blocking radio controls: $message', async ({ response, message }) => {
    stationsFetch.mockResolvedValueOnce(response());

    render(<RadioView onBack={vi.fn()} />);

    expect((await screen.findByRole('alert')).textContent).toBe(message);
    await waitFor(() => expect(screen.getByRole('button', { name: RADIO_MESSAGES.playButton }).hasAttribute('disabled')).toBe(false));
    expect(screen.queryByRole('button', { name: 'NPO Radio 1' })).toBeNull();
  });

  it('aborts station loading when leaving the screen', async () => {
    stationsFetch.mockImplementationOnce((_input, init) => new Promise((_resolve, reject) => {
      init?.signal?.addEventListener('abort', () => reject(new DOMException('Aborted', 'AbortError')));
    }));

    const { unmount } = render(<RadioView onBack={vi.fn()} />);
    await waitFor(() => expect(stationsFetch).toHaveBeenCalledTimes(1));
    const signal = stationsFetch.mock.calls[0][1]?.signal;

    unmount();

    expect(signal?.aborted).toBe(true);
    await Promise.resolve();
  });

  it('reports a network failure while loading stations', async () => {
    stationsFetch.mockRejectedValueOnce(new TypeError('Failed to fetch'));

    render(<RadioView onBack={vi.fn()} />);

    expect((await screen.findByRole('alert')).textContent).toBe(RADIO_MESSAGES.errorNetwork);
    expect(screen.queryByText(RADIO_MESSAGES.stationsLoading)).toBeNull();
  });
});
