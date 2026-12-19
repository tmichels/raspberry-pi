import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { getAccessToken } from './auth';
import { JOURNAL_LOG_MESSAGES, JOURNAL_LOG_SOURCES } from './journalLogMessages';
import { SseParser, type SseEvent } from './sseParser';

const STREAM_START_DATA = 'Journalstream gestart';
const STREAM_ERROR_DATA = 'Journalstream mislukt';
const MAX_LINES = 2000;
const BOTTOM_THRESHOLD_PX = 16;

interface LogEntry {
  id: number;
  text: string;
}

type ConnectionState =
  | 'connecting'
  | 'live'
  | 'stopped'
  | 'exited'
  | 'error'
  | 'auth-error';

interface Connection {
  controller: AbortController;
  reader: ReadableStreamDefaultReader<Uint8Array> | null;
}

function closeConnection(conn: Connection) {
  conn.controller.abort();
  conn.reader?.cancel().catch(() => undefined);
}

interface JournalLogViewProps {
  onBack: () => void;
  source: keyof typeof JOURNAL_LOG_SOURCES;
}

export default function JournalLogView({ onBack, source }: JournalLogViewProps) {
  const { endpoint, title, outputAriaLabel } = JOURNAL_LOG_SOURCES[source];
  const [lines, setLines] = useState<LogEntry[]>([]);
  const [connectionState, setConnectionState] = useState<ConnectionState>('connecting');
  const [statusMessage, setStatusMessage] = useState<string>(JOURNAL_LOG_MESSAGES.statusConnecting);
  const [isAlert, setIsAlert] = useState(false);
  const [follow, setFollow] = useState(true);
  const [pausedNewLines, setPausedNewLines] = useState(0);
  const [evictedCount, setEvictedCount] = useState(0);

  const titleRef = useRef<HTMLHeadingElement>(null);
  const outputRef = useRef<HTMLDivElement>(null);

  // De huidige verbinding; een verbinding is actief zolang ze hier staat.
  const connectionRef = useRef<Connection | null>(null);
  const rafIdRef = useRef<number | null>(null);
  const pendingLinesRef = useRef<string[]>([]);
  const linesRef = useRef<LogEntry[]>([]);
  const nextLineIdRef = useRef(1);
  const followRef = useRef(true);
  const lastScrollTopRef = useRef(0);
  const scrollAnchorRef = useRef<{ id: number; offset: number } | null>(null);
  const resetScrollOnNextRenderRef = useRef(false);

  const cancelScheduledFlush = useCallback(() => {
    if (rafIdRef.current !== null) {
      cancelAnimationFrame(rafIdRef.current);
      rafIdRef.current = null;
    }
  }, []);

  const cleanupStream = useCallback(() => {
    cancelScheduledFlush();
    pendingLinesRef.current = [];
    const conn = connectionRef.current;
    connectionRef.current = null;
    if (conn) closeConnection(conn);
  }, [cancelScheduledFlush]);

  const flushPendingLines = useCallback(() => {
    rafIdRef.current = null;
    const batch = pendingLinesRef.current;
    if (batch.length === 0) return;
    pendingLinesRef.current = [];

    const el = outputRef.current;
    if (!followRef.current && el) {
      const children = el.children;
      for (let i = 0; i < children.length; i += 1) {
        const child = children[i] as HTMLElement;
        if (child.offsetTop + child.offsetHeight > el.scrollTop) {
          const idAttr = child.dataset.lineId;
          if (idAttr) {
            scrollAnchorRef.current = {
              id: Number(idAttr),
              offset: child.offsetTop - el.scrollTop,
            };
          }
          break;
        }
      }
    }

    const added = batch.map((text) => ({
      id: nextLineIdRef.current++,
      text,
    }));
    const combined = [...linesRef.current, ...added];

    if (combined.length > MAX_LINES) {
      const overflow = combined.length - MAX_LINES;
      const trimmed = combined.slice(overflow);
      linesRef.current = trimmed;
      setLines(trimmed);
      setEvictedCount((prev) => prev + overflow);
    } else {
      linesRef.current = combined;
      setLines(combined);
    }

    if (!followRef.current) {
      setPausedNewLines((prev) => prev + batch.length);
    }
  }, []);

  const enqueueLine = useCallback(
    (line: string, conn: Connection) => {
      if (connectionRef.current !== conn) return;
      pendingLinesRef.current.push(line);
      if (rafIdRef.current === null) {
        rafIdRef.current = requestAnimationFrame(() => {
          if (connectionRef.current !== conn) return;
          flushPendingLines();
        });
      }
    },
    [flushPendingLines],
  );

  const startConnection = useCallback(async () => {
    cleanupStream();
    const conn: Connection = { controller: new AbortController(), reader: null };
    connectionRef.current = conn;
    const { controller } = conn;
    const isActive = () => connectionRef.current === conn;

    linesRef.current = [];
    setLines([]);
    setConnectionState('connecting');
    setStatusMessage(JOURNAL_LOG_MESSAGES.statusConnecting);
    setIsAlert(false);
    followRef.current = true;
    setFollow(true);
    setPausedNewLines(0);
    setEvictedCount(0);
    scrollAnchorRef.current = null;
    resetScrollOnNextRenderRef.current = true;
    lastScrollTopRef.current = 0;

    if (outputRef.current) {
      outputRef.current.scrollTop = 0;
      outputRef.current.scrollLeft = 0;
    }

    let token: string;
    try {
      token = await getAccessToken();
    } catch {
      if (!isActive()) return;
      setConnectionState('auth-error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorSessionExpired);
      setIsAlert(true);
      return;
    }

    if (!isActive()) return;

    let response: Response;
    try {
      response = await fetch(endpoint, {
        method: 'GET',
        headers: {
          Accept: 'text/event-stream',
          Authorization: `Bearer ${token}`,
        },
        signal: controller.signal,
      });
    } catch {
      if (!isActive()) return;
      setConnectionState('error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorNetwork);
      setIsAlert(true);
      return;
    }

    if (!isActive()) return;

    if (response.status === 401) {
      setConnectionState('auth-error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorSessionExpired);
      setIsAlert(true);
      return;
    }

    if (response.status === 503) {
      setConnectionState('error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorServiceUnavailable);
      setIsAlert(true);
      return;
    }

    if (!response.ok) {
      setConnectionState('error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorHttpStatus(response.status));
      setIsAlert(true);
      return;
    }

    const contentType = response.headers.get('content-type') ?? '';
    const mediaType = contentType.split(';', 1)[0].trim().toLowerCase();
    if (mediaType !== 'text/event-stream') {
      controller.abort();
      setConnectionState('error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorInvalidContentType);
      setIsAlert(true);
      return;
    }

    if (!response.body) {
      controller.abort();
      setConnectionState('error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorMissingBody);
      setIsAlert(true);
      return;
    }

    const reader = response.body.getReader();
    conn.reader = reader;
    const decoder = new TextDecoder('utf-8');
    const parser = new SseParser();

    const finish = (state: ConnectionState, message: string, alert: boolean) => {
      cancelScheduledFlush();
      flushPendingLines();
      connectionRef.current = null;
      closeConnection(conn);
      setConnectionState(state);
      setStatusMessage(message);
      setIsAlert(alert);
    };

    // Geeft true terug zodra de stream is afgesloten.
    const handleEvent = (evt: SseEvent): boolean => {
      if (!isActive()) return true;

      switch (evt.event) {
        case 'start':
          if (evt.data !== STREAM_START_DATA) {
            finish('error', JOURNAL_LOG_MESSAGES.errorProtocol, true);
            return true;
          }
          setConnectionState('live');
          setStatusMessage(JOURNAL_LOG_MESSAGES.statusLive);
          setIsAlert(false);
          return false;
        case 'line':
          enqueueLine(evt.data, conn);
          return false;
        case 'exit': {
          if (!/^-?\d+$/.test(evt.data)) {
            finish('error', JOURNAL_LOG_MESSAGES.errorProtocol, true);
            return true;
          }
          const exitCode = Number(evt.data);
          finish('exited', JOURNAL_LOG_MESSAGES.statusExited(exitCode), exitCode !== 0);
          return true;
        }
        case 'error':
          if (evt.data !== STREAM_ERROR_DATA) {
            finish('error', JOURNAL_LOG_MESSAGES.errorProtocol, true);
          } else {
            finish('error', JOURNAL_LOG_MESSAGES.errorStreamFailed, true);
          }
          return true;
        default:
          return false;
      }
    };

    try {
      while (true) {
        const { done, value } = await reader.read();
        if (!isActive()) return;

        const events = parser.feed(done ? decoder.decode() : decoder.decode(value, { stream: true }));
        for (const evt of events) {
          if (handleEvent(evt)) return;
        }

        if (done) {
          finish('error', JOURNAL_LOG_MESSAGES.errorDisconnected, true);
          return;
        }
      }
    } catch {
      if (!isActive()) return;
      finish('error', JOURNAL_LOG_MESSAGES.errorDisconnected, true);
    }
  }, [cancelScheduledFlush, cleanupStream, endpoint, enqueueLine, flushPendingLines]);

  useEffect(() => {
    titleRef.current?.focus();
    void startConnection();
    return () => {
      cleanupStream();
    };
  }, [cleanupStream, startConnection]);

  useLayoutEffect(() => {
    const el = outputRef.current;
    if (!el) return;

    if (resetScrollOnNextRenderRef.current) {
      resetScrollOnNextRenderRef.current = false;
      el.scrollTop = 0;
      el.scrollLeft = 0;
      lastScrollTopRef.current = 0;
      scrollAnchorRef.current = null;
      return;
    }

    if (followRef.current) {
      el.scrollTop = Math.max(0, el.scrollHeight - el.clientHeight);
      lastScrollTopRef.current = el.scrollTop;
      scrollAnchorRef.current = null;
    } else if (scrollAnchorRef.current) {
      const anchor = scrollAnchorRef.current;
      scrollAnchorRef.current = null;
      const anchorEl = el.querySelector<HTMLElement>(`[data-line-id="${anchor.id}"]`);
      if (anchorEl) {
        el.scrollTop = Math.max(0, anchorEl.offsetTop - anchor.offset);
      } else {
        el.scrollTop = 0;
      }
      lastScrollTopRef.current = el.scrollTop;
    }
  }, [lines]);

  function handleStop() {
    cleanupStream();
    setConnectionState('stopped');
    setStatusMessage(JOURNAL_LOG_MESSAGES.statusStopped);
    setIsAlert(false);
  }

  function handleReconnect() {
    void startConnection();
  }

  function handleJumpToLatest() {
    followRef.current = true;
    setFollow(true);
    setPausedNewLines(0);
    const el = outputRef.current;
    if (el) {
      el.scrollTop = Math.max(0, el.scrollHeight - el.clientHeight);
      lastScrollTopRef.current = el.scrollTop;
    }
  }

  function handleScroll() {
    const el = outputRef.current;
    if (!el) return;

    const currentScrollTop = el.scrollTop;
    const prevScrollTop = lastScrollTopRef.current;
    lastScrollTopRef.current = currentScrollTop;

    if (currentScrollTop === prevScrollTop) {
      return;
    }

    const isAtBottom = el.scrollHeight - currentScrollTop - el.clientHeight <= BOTTOM_THRESHOLD_PX;
    if (followRef.current && !isAtBottom && currentScrollTop < prevScrollTop) {
      followRef.current = false;
      setFollow(false);
    } else if (!followRef.current && isAtBottom) {
      followRef.current = true;
      setFollow(true);
      setPausedNewLines(0);
    }
  }

  const isStreaming = connectionState === 'connecting' || connectionState === 'live';
  const canReconnect =
    connectionState === 'stopped' || connectionState === 'exited' || connectionState === 'error';

  return (
    <section className="log-screen">
      <header className="log-header">
        <div className="log-header-main">
          <h1 ref={titleRef} tabIndex={-1} className="log-title">
            {title}
          </h1>
          <p className={`log-status${isAlert ? ' log-status--alert' : ''}`} role={isAlert ? 'alert' : 'status'} aria-live={isAlert ? undefined : 'polite'}>
            {statusMessage}
          </p>
        </div>
        <div className="log-actions">
          {isStreaming && (
            <button type="button" onClick={handleStop}>
              {JOURNAL_LOG_MESSAGES.stopButton}
            </button>
          )}
          {canReconnect && (
            <button type="button" onClick={handleReconnect}>
              {JOURNAL_LOG_MESSAGES.reconnectButton}
            </button>
          )}
          {!follow && (
            <button type="button" onClick={handleJumpToLatest}>
              {JOURNAL_LOG_MESSAGES.jumpToLatestButton}
            </button>
          )}
          <button type="button" onClick={onBack}>
            {JOURNAL_LOG_MESSAGES.backButton}
          </button>
        </div>
      </header>

      {(connectionState === 'live' && lines.length === 0) || !follow || evictedCount > 0 ? (
        <div className="log-notices">
          {connectionState === 'live' && lines.length === 0 && (
            <p className="log-notice">{JOURNAL_LOG_MESSAGES.emptyStream}</p>
          )}
          {!follow && (
            <p className="log-notice">{JOURNAL_LOG_MESSAGES.newLinesCount(pausedNewLines)}</p>
          )}
          {evictedCount > 0 && (
            <p className="log-notice">{JOURNAL_LOG_MESSAGES.evictedLinesCount(evictedCount)}</p>
          )}
        </div>
      ) : null}

      <div
        ref={outputRef}
        className="log-output"
        role="region"
        aria-label={outputAriaLabel}
        tabIndex={0}
        onScroll={handleScroll}
      >
        {lines.map((entry) => (
          <div key={entry.id} data-line-id={entry.id} className="log-line">
            {entry.text}
          </div>
        ))}
      </div>
    </section>
  );
}
