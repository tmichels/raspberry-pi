import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { StrictMode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import SharedJournalLogView from './JournalLogView';
import { JOURNAL_LOG_MESSAGES, JOURNAL_LOG_SOURCES } from './journalLogMessages';
import { getAccessToken } from './auth';

vi.mock('./auth', () => ({
  getAccessToken: vi.fn(),
}));

const encoder = new TextEncoder();
const source = 'journal-logs';
const { title, outputAriaLabel } = JOURNAL_LOG_SOURCES[source];

function JournalLogView({ onBack }: { onBack: () => void }) {
  return <SharedJournalLogView source={source} onBack={onBack} />;
}

function createControlledStream() {
  let controller!: ReadableStreamDefaultController<Uint8Array>;
  let cancelled = false;
  const stream = new ReadableStream<Uint8Array>({
    start(ctrl) {
      controller = ctrl;
    },
    cancel() {
      cancelled = true;
    },
  });

  return {
    stream,
    push(text: string) {
      controller.enqueue(encoder.encode(text));
    },
    pushBytes(bytes: Uint8Array) {
      controller.enqueue(bytes);
    },
    close() {
      controller.close();
    },
    error(err: unknown) {
      controller.error(err);
    },
    isCancelled() {
      return cancelled;
    },
  };
}

let rafQueue: Array<{ id: number; cb: FrameRequestCallback }> = [];
let nextRafId = 1;

function flushAnimationFrames() {
  const pending = rafQueue;
  rafQueue = [];
  for (const item of pending) {
    item.cb(performance.now());
  }
}

beforeEach(() => {
  rafQueue = [];
  nextRafId = 1;
  vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => {
    const id = nextRafId++;
    rafQueue.push({ id, cb });
    return id;
  });
  vi.stubGlobal('cancelAnimationFrame', (id: number) => {
    rafQueue = rafQueue.filter((item) => item.id !== id);
  });
  vi.mocked(getAccessToken).mockResolvedValue('test-token-1');
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('JournalLogView', () => {
  it('sends GET with Authorization Bearer and Accept text/event-stream, handles start, lines, Unicode splits, XSS text, and exit 0', async () => {
    const ctrl = createControlledStream();
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(ctrl.stream, {
        status: 200,
        headers: { 'Content-Type': 'text/event-stream; charset=utf-8' },
      }),
    );
    vi.stubGlobal('fetch', fetchMock);

    render(<JournalLogView onBack={vi.fn()} />);

    expect(document.activeElement).toBe(
      screen.getByRole('heading', { name: title }),
    );
    expect(screen.getByRole('status').textContent).toBe(JOURNAL_LOG_MESSAGES.statusConnecting);

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe('/api/commands/journal/button-listener');
    expect(init.method).toBe('GET');
    expect(init.headers).toEqual({
      Accept: 'text/event-stream',
      Authorization: 'Bearer test-token-1',
    });

    await act(async () => {
      ctrl.push(':heartbeat\n\nevent: start\ndata: Journalstream gestart\n\n');
    });

    await waitFor(() => {
      expect(screen.getByRole('status').textContent).toBe(JOURNAL_LOG_MESSAGES.statusLive);
    });
    expect(screen.getByText(JOURNAL_LOG_MESSAGES.emptyStream)).toBeDefined();

    // Multi-byte UTF-8 euro sign (€ = E2 82 AC) split across two chunks + <script>alert(1)</script>
    const prefix = encoder.encode('event: line\ndata: ');
    const euroBytes = encoder.encode('€');
    const suffix = encoder.encode(' <script>alert(1)</script>\n\n');
    const firstChunk = new Uint8Array(prefix.length + 1);
    firstChunk.set(prefix);
    firstChunk.set(euroBytes.slice(0, 1), prefix.length);
    const secondChunk = new Uint8Array(2 + suffix.length);
    secondChunk.set(euroBytes.slice(1), 0);
    secondChunk.set(suffix, 2);

    await act(async () => {
      ctrl.pushBytes(firstChunk);
      ctrl.pushBytes(secondChunk);
    });
    await act(async () => {
      flushAnimationFrames();
    });

    const output = screen.getByRole('region', { name: outputAriaLabel });
    expect(output.textContent).toContain('€ <script>alert(1)</script>');
    expect(output.querySelector('script')).toBeNull();
    expect(screen.queryByText(JOURNAL_LOG_MESSAGES.emptyStream)).toBeNull();

    // Unrecognized event is ignored
    await act(async () => {
      ctrl.push('event: unknown\ndata: negeren\n\n');
      flushAnimationFrames();
    });
    expect(output.textContent).not.toContain('negeren');

    // Exit 0 closes and shows status (not alert), offers Opnieuw verbinden
    await act(async () => {
      ctrl.push('event: exit\ndata: 0\n\n');
    });

    await waitFor(() => {
      expect(screen.getByRole('status').textContent).toBe(JOURNAL_LOG_MESSAGES.statusExited(0));
    });
    expect(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.reconnectButton })).toBeDefined();
    expect(screen.queryByRole('button', { name: JOURNAL_LOG_MESSAGES.stopButton })).toBeNull();
  });

  it('treats non-zero exit code and error event as alerts while flushing prior lines first', async () => {
    const ctrl = createControlledStream();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(ctrl.stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      ),
    );

    render(<JournalLogView onBack={vi.fn()} />);

    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1));

    await act(async () => {
      ctrl.push(
        'event: start\ndata: Journalstream gestart\n\n' +
          'event: line\ndata: laatste regel voor exit\n\n' +
          'event: exit\ndata: 1\n\n',
      );
    });

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(JOURNAL_LOG_MESSAGES.statusExited(1));
    });
    expect(
      screen.getByRole('region', { name: outputAriaLabel }).textContent,
    ).toContain('laatste regel voor exit');
  });

  it('handles error event and stops processing further events', async () => {
    const ctrl = createControlledStream();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(ctrl.stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      ),
    );

    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1));

    await act(async () => {
      ctrl.push(
        'event: start\ndata: Journalstream gestart\n\n' +
          'event: error\ndata: Journalstream mislukt\n\n' +
          'event: line\ndata: mag niet verschijnen\n\n',
      );
      flushAnimationFrames();
    });

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(JOURNAL_LOG_MESSAGES.errorStreamFailed);
    });
    expect(
      screen.getByRole('region', { name: outputAriaLabel }).textContent,
    ).not.toContain('mag niet verschijnen');
  });

  it('shows protocol error on invalid start data or non-numeric exit code', async () => {
    const ctrl = createControlledStream();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(ctrl.stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      ),
    );

    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1));

    await act(async () => {
      ctrl.push('event: start\ndata: onverwacht\n\nevent: line\ndata: na-fout\n\n');
      flushAnimationFrames();
    });

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(JOURNAL_LOG_MESSAGES.errorProtocol);
    });
    expect(
      screen.getByRole('region', { name: outputAriaLabel }).textContent,
    ).not.toContain('na-fout');
  });

  it('handles HTTP 401 and token errors without offering reconnect', async () => {
    vi.mocked(getAccessToken).mockRejectedValueOnce(new Error('Token verlopen'));
    render(<JournalLogView onBack={vi.fn()} />);

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(JOURNAL_LOG_MESSAGES.errorSessionExpired);
    });
    expect(screen.queryByRole('button', { name: JOURNAL_LOG_MESSAGES.reconnectButton })).toBeNull();
    expect(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.backButton })).toBeDefined();

    cleanup();

    vi.mocked(getAccessToken).mockResolvedValueOnce('token-401');
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('Unauthorized', { status: 401 })));
    render(<JournalLogView onBack={vi.fn()} />);

    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(JOURNAL_LOG_MESSAGES.errorSessionExpired);
    });
    expect(screen.queryByRole('button', { name: JOURNAL_LOG_MESSAGES.reconnectButton })).toBeNull();
  });

  it('handles HTTP 503, other HTTP errors without body, wrong content-type, missing body, network error, and unexpected close', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response('te druk', { status: 503 })),
    );
    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(
        JOURNAL_LOG_MESSAGES.errorServiceUnavailable,
      );
    });
    cleanup();

    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(new Response('geheime stacktrace', { status: 500 })),
    );
    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(JOURNAL_LOG_MESSAGES.errorHttpStatus(500));
      expect(screen.getByRole('alert').textContent).not.toContain('geheime stacktrace');
    });
    cleanup();

    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response('ok', { status: 200, headers: { 'Content-Type': 'application/json' } }),
      ),
    );
    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(
        JOURNAL_LOG_MESSAGES.errorInvalidContentType,
      );
    });
    cleanup();

    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        status: 200,
        headers: new Headers({ 'Content-Type': 'text/event-stream' }),
        body: null,
      } as unknown as Response),
    );
    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(JOURNAL_LOG_MESSAGES.errorMissingBody);
    });
    cleanup();

    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('NetworkError')));
    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(JOURNAL_LOG_MESSAGES.errorNetwork);
    });
    cleanup();

    const ctrl = createControlledStream();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(ctrl.stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      ),
    );
    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1));
    await act(async () => {
      ctrl.push('event: start\ndata: Journalstream gestart\n\n');
      ctrl.close();
    });
    await waitFor(() => {
      expect(screen.getByRole('alert').textContent).toBe(JOURNAL_LOG_MESSAGES.errorDisconnected);
    });
  });

  it('stops stream cleanly, discards queued RAF lines, and clears old session on reconnect', async () => {
    const ctrl1 = createControlledStream();
    const ctrl2 = createControlledStream();
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(ctrl1.stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      )
      .mockResolvedValueOnce(
        new Response(ctrl2.stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      );
    vi.stubGlobal('fetch', fetchMock);
    vi.mocked(getAccessToken)
      .mockResolvedValueOnce('token-1')
      .mockResolvedValueOnce('token-2');

    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));

    await act(async () => {
      ctrl1.push('event: start\ndata: Journalstream gestart\n\nevent: line\ndata: zichtbare regel\n\n');
    });
    await act(async () => {
      flushAnimationFrames();
    });
    expect(
      screen.getByRole('region', { name: outputAriaLabel }).textContent,
    ).toContain('zichtbare regel');

    // Push a line that is still queued in RAF when user clicks Stoppen
    await act(async () => {
      ctrl1.push('event: line\ndata: niet-verwerkte regel\n\n');
    });

    fireEvent.click(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.stopButton }));

    await act(async () => {
      flushAnimationFrames();
    });

    expect(screen.getByRole('status').textContent).toBe(JOURNAL_LOG_MESSAGES.statusStopped);
    const output = screen.getByRole('region', { name: outputAriaLabel });
    expect(output.textContent).toContain('zichtbare regel');
    expect(output.textContent).not.toContain('niet-verwerkte regel');
    expect(ctrl1.isCancelled()).toBe(true);

    // Reconnect clears old lines and requests a fresh token
    fireEvent.click(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.reconnectButton }));

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    expect(fetchMock.mock.calls[1][1].headers.Authorization).toBe('Bearer token-2');
    expect(output.textContent).toBe('');
  });

  it('prevents duplicate active connections in React StrictMode and cancels on unmount', async () => {
    const ctrl1 = createControlledStream();
    const ctrl2 = createControlledStream();
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        new Response(ctrl1.stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      )
      .mockResolvedValueOnce(
        new Response(ctrl2.stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      );
    vi.stubGlobal('fetch', fetchMock);

    const { unmount } = render(
      <StrictMode>
        <JournalLogView onBack={vi.fn()} />
      </StrictMode>,
    );

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    unmount();
    expect(ctrl1.isCancelled() || ctrl2.isCancelled()).toBe(true);
  });

  it('caps buffer at 2000 lines and tracks evicted count and paused new lines', async () => {
    const ctrl = createControlledStream();
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(ctrl.stream, {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      ),
    );

    render(<JournalLogView onBack={vi.fn()} />);
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1));

    let payload = 'event: start\ndata: Journalstream gestart\n\n';
    for (let i = 1; i <= 2001; i += 1) {
      payload += `event: line\ndata: regel-${i}\n\n`;
    }

    await act(async () => {
      ctrl.push(payload);
    });
    await act(async () => {
      flushAnimationFrames();
    });

    const output = screen.getByRole('region', { name: outputAriaLabel });
    expect(output.children.length).toBe(2000);
    expect(output.children[0].textContent).toBe('regel-2');
    expect(output.children[1999].textContent).toBe('regel-2001');
    expect(screen.getByText(JOURNAL_LOG_MESSAGES.evictedLinesCount(1))).toBeDefined();

    // Simulate scrolling up to pause following
    Object.defineProperty(output, 'scrollHeight', { value: 1000, configurable: true });
    Object.defineProperty(output, 'clientHeight', { value: 200, configurable: true });
    output.scrollTop = 800;
    fireEvent.scroll(output);
    output.scrollTop = 400;
    fireEvent.scroll(output);

    expect(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.jumpToLatestButton })).toBeDefined();

    await act(async () => {
      ctrl.push('event: line\ndata: regel-2002\n\nevent: line\ndata: regel-2003\n\n');
    });
    await act(async () => {
      flushAnimationFrames();
    });

    expect(screen.getByText(JOURNAL_LOG_MESSAGES.newLinesCount(2))).toBeDefined();
    expect(screen.getByText(JOURNAL_LOG_MESSAGES.evictedLinesCount(3))).toBeDefined();

    fireEvent.click(screen.getByRole('button', { name: JOURNAL_LOG_MESSAGES.jumpToLatestButton }));
    expect(screen.queryByRole('button', { name: JOURNAL_LOG_MESSAGES.jumpToLatestButton })).toBeNull();
  });
});
