import { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { getAccessToken } from './auth';
import { JOURNAL_LOG_MESSAGES } from './journalLogMessages';
import { SseParser } from './sseParser';

const JOURNAL_ENDPOINT = '/api/commands/journal/button-listener';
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

interface JournalLogViewProps {
  onBack: () => void;
}

export default function JournalLogView({ onBack }: JournalLogViewProps) {
  const [lines, setLines] = useState<LogEntry[]>([]);
  const [connectionState, setConnectionState] = useState<ConnectionState>('connecting');
  const [statusMessage, setStatusMessage] = useState<string>(JOURNAL_LOG_MESSAGES.statusConnecting);
  const [isAlert, setIsAlert] = useState(false);
  const [follow, setFollow] = useState(true);
  const [pausedNewLines, setPausedNewLines] = useState(0);
  const [evictedCount, setEvictedCount] = useState(0);

  const titleRef = useRef<HTMLHeadingElement>(null);
  const outputRef = useRef<HTMLDivElement>(null);

  const activeSessionIdRef = useRef(0);
  const abortControllerRef = useRef<AbortController | null>(null);
  const readerRef = useRef<ReadableStreamDefaultReader<Uint8Array> | null>(null);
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
    activeSessionIdRef.current += 1;
    cancelScheduledFlush();
    pendingLinesRef.current = [];

    const controller = abortControllerRef.current;
    abortControllerRef.current = null;
    if (controller) {
      controller.abort();
    }

    const reader = readerRef.current;
    readerRef.current = null;
    if (reader) {
      reader.cancel().catch(() => undefined);
    }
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
    (line: string, sessionId: number) => {
      if (sessionId !== activeSessionIdRef.current) return;
      pendingLinesRef.current.push(line);
      if (rafIdRef.current === null) {
        rafIdRef.current = requestAnimationFrame(() => {
          if (sessionId !== activeSessionIdRef.current) return;
          flushPendingLines();
        });
      }
    },
    [flushPendingLines],
  );

  const startConnection = useCallback(async () => {
    cleanupStream();
    const sessionId = activeSessionIdRef.current;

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
      if (sessionId !== activeSessionIdRef.current) return;
      setConnectionState('auth-error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorSessionExpired);
      setIsAlert(true);
      return;
    }

    if (sessionId !== activeSessionIdRef.current) return;

    const controller = new AbortController();
    abortControllerRef.current = controller;

    let response: Response;
    try {
      response = await fetch(JOURNAL_ENDPOINT, {
        method: 'GET',
        headers: {
          Accept: 'text/event-stream',
          Authorization: `Bearer ${token}`,
        },
        signal: controller.signal,
      });
    } catch {
      if (sessionId !== activeSessionIdRef.current || controller.signal.aborted) return;
      setConnectionState('error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorNetwork);
      setIsAlert(true);
      return;
    }

    if (sessionId !== activeSessionIdRef.current || controller.signal.aborted) return;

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
    readerRef.current = reader;
    const decoder = new TextDecoder('utf-8');
    const parser = new SseParser();

    const failProtocol = () => {
      cancelScheduledFlush();
      flushPendingLines();
      activeSessionIdRef.current += 1;
      controller.abort();
      reader.cancel().catch(() => undefined);
      readerRef.current = null;
      abortControllerRef.current = null;
      setConnectionState('error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorProtocol);
      setIsAlert(true);
    };

    try {
      while (true) {
        const { done, value } = await reader.read();
        if (sessionId !== activeSessionIdRef.current || controller.signal.aborted) return;

        if (done) {
          const tail = decoder.decode();
          if (tail) {
            const events = parser.feed(tail);
            for (const evt of events) {
              if (sessionId !== activeSessionIdRef.current) return;
              if (evt.event === 'line') {
                enqueueLine(evt.data, sessionId);
              } else if (evt.event === 'start') {
                if (evt.data !== 'Journalstream gestart') {
                  failProtocol();
                  return;
                }
                setConnectionState('live');
                setStatusMessage(JOURNAL_LOG_MESSAGES.statusLive);
                setIsAlert(false);
              } else if (evt.event === 'exit') {
                if (!/^-?\d+$/.test(evt.data)) {
                  failProtocol();
                  return;
                }
                const exitCode = Number(evt.data);
                cancelScheduledFlush();
                flushPendingLines();
                activeSessionIdRef.current += 1;
                readerRef.current = null;
                abortControllerRef.current = null;
                setConnectionState('exited');
                setStatusMessage(JOURNAL_LOG_MESSAGES.statusExited(exitCode));
                setIsAlert(exitCode !== 0);
                return;
              } else if (evt.event === 'error') {
                if (evt.data !== 'Journalstream mislukt') {
                  failProtocol();
                  return;
                }
                cancelScheduledFlush();
                flushPendingLines();
                activeSessionIdRef.current += 1;
                readerRef.current = null;
                abortControllerRef.current = null;
                setConnectionState('error');
                setStatusMessage(JOURNAL_LOG_MESSAGES.errorStreamFailed);
                setIsAlert(true);
                return;
              }
            }
          }

          cancelScheduledFlush();
          flushPendingLines();
          activeSessionIdRef.current += 1;
          readerRef.current = null;
          abortControllerRef.current = null;
          setConnectionState('error');
          setStatusMessage(JOURNAL_LOG_MESSAGES.errorDisconnected);
          setIsAlert(true);
          return;
        }

        const chunk = decoder.decode(value, { stream: true });
        const events = parser.feed(chunk);

        for (const evt of events) {
          if (sessionId !== activeSessionIdRef.current || controller.signal.aborted) return;

          if (evt.event === 'start') {
            if (evt.data !== 'Journalstream gestart') {
              failProtocol();
              return;
            }
            setConnectionState('live');
            setStatusMessage(JOURNAL_LOG_MESSAGES.statusLive);
            setIsAlert(false);
          } else if (evt.event === 'line') {
            enqueueLine(evt.data, sessionId);
          } else if (evt.event === 'exit') {
            if (!/^-?\d+$/.test(evt.data)) {
              failProtocol();
              return;
            }
            const exitCode = Number(evt.data);
            cancelScheduledFlush();
            flushPendingLines();
            activeSessionIdRef.current += 1;
            controller.abort();
            reader.cancel().catch(() => undefined);
            readerRef.current = null;
            abortControllerRef.current = null;
            setConnectionState('exited');
            setStatusMessage(JOURNAL_LOG_MESSAGES.statusExited(exitCode));
            setIsAlert(exitCode !== 0);
            return;
          } else if (evt.event === 'error') {
            if (evt.data !== 'Journalstream mislukt') {
              failProtocol();
              return;
            }
            cancelScheduledFlush();
            flushPendingLines();
            activeSessionIdRef.current += 1;
            controller.abort();
            reader.cancel().catch(() => undefined);
            readerRef.current = null;
            abortControllerRef.current = null;
            setConnectionState('error');
            setStatusMessage(JOURNAL_LOG_MESSAGES.errorStreamFailed);
            setIsAlert(true);
            return;
          }
        }
      }
    } catch {
      if (sessionId !== activeSessionIdRef.current || controller.signal.aborted) return;
      cancelScheduledFlush();
      flushPendingLines();
      activeSessionIdRef.current += 1;
      readerRef.current = null;
      abortControllerRef.current = null;
      setConnectionState('error');
      setStatusMessage(JOURNAL_LOG_MESSAGES.errorDisconnected);
      setIsAlert(true);
    }
  }, [cancelScheduledFlush, cleanupStream, enqueueLine, flushPendingLines]);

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
            {JOURNAL_LOG_MESSAGES.title}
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
        aria-label={JOURNAL_LOG_MESSAGES.outputAriaLabel}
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
