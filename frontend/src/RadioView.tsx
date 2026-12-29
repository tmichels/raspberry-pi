import { useCallback, useEffect, useRef, useState } from 'react';
import { getAccessToken } from './auth';
import { RADIO_MESSAGES } from './radioMessages';

const RADIO_ENDPOINT = '/radio/api/radio';

type RadioState = 'STOPPED' | 'LOADING' | 'PLAYING';
type RadioAction = 'play' | 'play-url' | 'stop' | 'status';
type RadioRequest =
  | { action: 'play' | 'stop' | 'status' }
  | { action: 'play-url'; url: string };

interface ConfiguredStation {
  name: string;
  url: string;
}

interface RadioStation {
  name: string | null;
  favicon: string | null;
  country: string | null;
  language: string | null;
  tags: string | null;
  codec: string | null;
  bitrate: number | null;
  homepage: string | null;
  urlResolved?: string | null;
}

interface RadioStatus {
  state: RadioState;
  station: RadioStation | null;
  title: string | null;
  streamUrl?: string | null;
}

interface ActiveRequest {
  controller: AbortController;
}

interface RadioViewProps {
  onBack: () => void;
}

function isStringOrNull(value: unknown): value is string | null {
  return value === null || typeof value === 'string';
}

function isConfiguredStations(value: unknown): value is ConfiguredStation[] {
  return Array.isArray(value) && value.every((station: unknown) =>
    typeof station === 'object' &&
    station !== null &&
    'name' in station && typeof station.name === 'string' &&
    'url' in station && typeof station.url === 'string',
  );
}

function isRadioStatus(value: unknown): value is RadioStatus {
  if (typeof value !== 'object' || value === null) return false;
  const candidate = value as Record<string, unknown>;
  if (
    candidate.state !== 'STOPPED' &&
    candidate.state !== 'LOADING' &&
    candidate.state !== 'PLAYING'
  ) {
    return false;
  }
  if (!isStringOrNull(candidate.title)) return false;
  if (candidate.streamUrl !== undefined && !isStringOrNull(candidate.streamUrl)) return false;
  if (candidate.station === null) return true;
  if (typeof candidate.station !== 'object') return false;

  const station = candidate.station as Record<string, unknown>;
  return (
    isStringOrNull(station.name) &&
    isStringOrNull(station.favicon) &&
    isStringOrNull(station.country) &&
    isStringOrNull(station.language) &&
    isStringOrNull(station.tags) &&
    isStringOrNull(station.codec) &&
    (station.bitrate === null ||
      (typeof station.bitrate === 'number' && Number.isInteger(station.bitrate))) &&
    isStringOrNull(station.homepage) &&
    (station.urlResolved === undefined || isStringOrNull(station.urlResolved))
  );
}

function getAllowedUrl(value: string | null, protocols: string[]): string | null {
  if (!value) return null;
  try {
    const url = new URL(value);
    return protocols.includes(url.protocol) ? url.href : null;
  } catch {
    return null;
  }
}

function formatCommaSeparated(value: string): string {
  return value
    .split(',')
    .map((part) => part.trim())
    .filter(Boolean)
    .join(', ');
}

function nonEmpty(value: string | null): string | null {
  return value?.trim() ? value : null;
}

export default function RadioView({ onBack }: RadioViewProps) {
  const [radioStatus, setRadioStatus] = useState<RadioStatus | null>(null);
  const [busy, setBusy] = useState<RadioAction | null>('status');
  const [errorMessage, setErrorMessage] = useState('');
  const [stations, setStations] = useState<ConfiguredStation[] | null>(null);
  const [stationsError, setStationsError] = useState('');
  const [elapsedSeconds, setElapsedSeconds] = useState(0);
  const [failedFavicon, setFailedFavicon] = useState<string | null>(null);
  const titleRef = useRef<HTMLHeadingElement>(null);
  const requestRef = useRef<ActiveRequest | null>(null);

  const runRequest = useCallback(async (command: RadioRequest) => {
    if (requestRef.current) return;

    const { action } = command;
    const isPlayback = action === 'play' || action === 'play-url';
    const request: ActiveRequest = { controller: new AbortController() };
    requestRef.current = request;
    setBusy(action);
    setErrorMessage('');
    if (isPlayback) {
      setRadioStatus(null);
      setElapsedSeconds(0);
      setFailedFavicon(null);
    }

    const isCurrent = () => requestRef.current === request && !request.controller.signal.aborted;
    const fail = (message: string) => {
      if (!isCurrent()) return;
      if (isPlayback) setRadioStatus(null);
      setErrorMessage(message);
    };

    try {
      let token: string;
      try {
        token = await getAccessToken();
      } catch (error) {
        fail(error instanceof Error && error.message
          ? error.message
          : RADIO_MESSAGES.errorSessionExpired);
        return;
      }
      if (!isCurrent()) return;

      let response: Response;
      try {
        response = await fetch(`${RADIO_ENDPOINT}/${action}`, {
          method: action === 'status' ? 'GET' : 'POST',
          headers: {
            Accept: 'application/json',
            Authorization: `Bearer ${token}`,
            ...(command.action === 'play-url' ? { 'Content-Type': 'application/json' } : {}),
          },
          ...(command.action === 'play-url' ? { body: JSON.stringify({ url: command.url }) } : {}),
          signal: request.controller.signal,
        });
      } catch {
        fail(RADIO_MESSAGES.errorNetwork);
        return;
      }
      if (!isCurrent()) return;

      if (response.status === 401) {
        fail(RADIO_MESSAGES.errorSessionExpired);
        return;
      }
      if (!response.ok) {
        let detail = '';
        const contentType = response.headers.get('content-type') ?? '';
        if (response.status === 500 && contentType.toLowerCase().includes('application/problem+json')) {
          try {
            const problem: unknown = await response.json();
            if (
              typeof problem === 'object' &&
              problem !== null &&
              'detail' in problem &&
              typeof problem.detail === 'string' &&
              problem.detail.trim()
            ) {
              detail = problem.detail;
            }
          } catch {
            // The generic HTTP message is used when the problem response is malformed.
          }
        }
        fail(detail || RADIO_MESSAGES.errorHttpStatus(response.status));
        return;
      }

      if (action === 'stop') {
        if (response.status !== 204) {
          fail(RADIO_MESSAGES.errorUnexpectedResponse);
          return;
        }
        setRadioStatus({ state: 'STOPPED', station: null, title: null });
        return;
      }

      if (response.status !== 200) {
        fail(RADIO_MESSAGES.errorUnexpectedResponse);
        return;
      }

      try {
        const result: unknown = await response.json();
        if (!isRadioStatus(result)) {
          fail(RADIO_MESSAGES.errorUnexpectedResponse);
          return;
        }
        if (isCurrent()) {
          setRadioStatus(result);
          setFailedFavicon(null);
        }
      } catch {
        fail(RADIO_MESSAGES.errorUnexpectedResponse);
      }
    } finally {
      if (requestRef.current === request) {
        requestRef.current = null;
        setBusy(null);
      }
    }
  }, []);

  useEffect(() => {
    titleRef.current?.focus();
    let cancelled = false;
    const stationsController = new AbortController();
    const loadStations = async () => {
      const fail = (message: string) => {
        if (!cancelled) setStationsError(message);
      };
      let token: string;
      try {
        token = await getAccessToken();
      } catch (error) {
        fail(error instanceof Error && error.message
          ? error.message
          : RADIO_MESSAGES.errorSessionExpired);
        return;
      }
      if (cancelled) return;

      let response: Response;
      try {
        response = await fetch(`${RADIO_ENDPOINT}/stations`, {
          method: 'GET',
          headers: {
            Accept: 'application/json',
            Authorization: `Bearer ${token}`,
          },
          signal: stationsController.signal,
        });
      } catch {
        fail(RADIO_MESSAGES.errorNetwork);
        return;
      }
      if (cancelled) return;
      if (response.status === 401) {
        fail(RADIO_MESSAGES.errorSessionExpired);
        return;
      }
      if (!response.ok) {
        fail(RADIO_MESSAGES.errorHttpStatus(response.status));
        return;
      }
      if (response.status !== 200) {
        fail(RADIO_MESSAGES.errorUnexpectedResponse);
        return;
      }
      try {
        const result: unknown = await response.json();
        if (!isConfiguredStations(result)) {
          fail(RADIO_MESSAGES.errorUnexpectedResponse);
          return;
        }
        if (!cancelled) setStations(result);
      } catch {
        fail(RADIO_MESSAGES.errorUnexpectedResponse);
      }
    };
    queueMicrotask(() => {
      if (!cancelled) {
        void runRequest({ action: 'status' });
        void loadStations();
      }
    });
    return () => {
      cancelled = true;
      stationsController.abort();
      const request = requestRef.current;
      requestRef.current = null;
      request?.controller.abort();
    };
  }, [runRequest]);

  useEffect(() => {
    if (busy !== 'play' && busy !== 'play-url') return;
    const timer = window.setInterval(() => {
      setElapsedSeconds((seconds) => seconds + 1);
    }, 1000);
    return () => window.clearInterval(timer);
  }, [busy]);

  const stateMessage = busy === 'play'
    ? RADIO_MESSAGES.statusSearching
    : busy === 'play-url'
      ? RADIO_MESSAGES.statusStationLoading
      : busy === 'stop'
        ? RADIO_MESSAGES.statusStopping
        : busy === 'status'
          ? RADIO_MESSAGES.statusLoading
          : radioStatus?.state === 'STOPPED'
            ? RADIO_MESSAGES.statusStopped
            : radioStatus?.state === 'LOADING'
              ? RADIO_MESSAGES.statusStationLoading
              : radioStatus?.state === 'PLAYING'
                ? RADIO_MESSAGES.statusPlaying
                : RADIO_MESSAGES.statusUnknown;

  const isBusy = busy !== null;
  const canStop = radioStatus?.state !== 'STOPPED';
  const station = radioStatus?.station;
  const favicon = getAllowedUrl(station?.favicon ?? null, ['https:']);
  const homepage = getAllowedUrl(station?.homepage ?? null, ['http:', 'https:']);
  const streamUrl = nonEmpty(radioStatus?.streamUrl ?? station?.urlResolved ?? null);
  const configuredStation = stations?.find((preset) => preset.url === streamUrl);
  const name = nonEmpty(station?.name ?? configuredStation?.name ?? null);
  const country = nonEmpty(station?.country ?? null);
  const language = nonEmpty(station?.language ?? null);
  const tags = nonEmpty(station?.tags ?? null);
  const codec = nonEmpty(station?.codec ?? null);
  const bitrate = station?.bitrate && station.bitrate > 0 ? `${station.bitrate} kbit/s` : null;
  const quality = [codec, bitrate].filter(Boolean).join(' · ');
  const showStation =
    (radioStatus?.state === 'LOADING' || radioStatus?.state === 'PLAYING') &&
    (station != null || streamUrl !== null);

  return (
    <section className="radio-screen">
      <header className="log-header">
        <div className="log-header-main">
          <h1 ref={titleRef} tabIndex={-1} className="log-title radio-title">
            {RADIO_MESSAGES.title}
          </h1>
          <p className="log-status" role="status" aria-live="polite">
            {stateMessage}
            {(busy === 'play' || busy === 'play-url') && <span aria-hidden="true"> ({elapsedSeconds} s)</span>}
          </p>
        </div>
        <div className="log-actions">
          <button type="button" disabled={isBusy} onClick={() => void runRequest({ action: 'play' })}>
            {radioStatus?.state === 'LOADING' || radioStatus?.state === 'PLAYING'
              ? RADIO_MESSAGES.newStationButton
              : RADIO_MESSAGES.playButton}
          </button>
          <button type="button" disabled={isBusy || !canStop} onClick={() => void runRequest({ action: 'stop' })}>
            {RADIO_MESSAGES.stopButton}
          </button>
          <button type="button" disabled={isBusy} onClick={() => void runRequest({ action: 'status' })}>
            {RADIO_MESSAGES.statusButton}
          </button>
          <button type="button" onClick={onBack}>{RADIO_MESSAGES.backButton}</button>
        </div>
      </header>

      {errorMessage && <p className="radio-error" role="alert">{errorMessage}</p>}

      <section className="radio-presets" aria-labelledby="radio-presets-title">
        <h2 id="radio-presets-title">{RADIO_MESSAGES.stationsTitle}</h2>
        {stationsError
          ? <p className="radio-error" role="alert">{stationsError}</p>
          : stations === null
            ? <p>{RADIO_MESSAGES.stationsLoading}</p>
            : stations.length === 0
              ? <p>{RADIO_MESSAGES.stationsEmpty}</p>
              : (
                <div className="log-actions">
                  {stations.map((preset, index) => (
                    <button
                      key={`${preset.url}-${index}`}
                      type="button"
                      disabled={isBusy}
                      onClick={() => void runRequest({ action: 'play-url', url: preset.url })}
                    >
                      {preset.name}
                    </button>
                  ))}
                </div>
              )}
      </section>

      {showStation && (
        <article
          className={`radio-station${favicon && failedFavicon !== favicon ? ' radio-station--with-favicon' : ''}`}
          aria-label={name ?? RADIO_MESSAGES.title}
        >
          {favicon && failedFavicon !== favicon && (
            <img
              className="radio-favicon"
              src={favicon}
              alt=""
              onError={() => setFailedFavicon(favicon)}
            />
          )}
          <div className="radio-station-info">
            {name && <h2>{name}</h2>}
            <dl className="radio-details">
              <div><dt>{RADIO_MESSAGES.titleLabel}</dt><dd>{nonEmpty(radioStatus?.title ?? null) ?? RADIO_MESSAGES.noTitle}</dd></div>
              {country && <div><dt>{RADIO_MESSAGES.countryLabel}</dt><dd>{country}</dd></div>}
              {language && <div><dt>{RADIO_MESSAGES.languageLabel}</dt><dd>{formatCommaSeparated(language)}</dd></div>}
              {tags && <div><dt>{RADIO_MESSAGES.tagsLabel}</dt><dd>{formatCommaSeparated(tags)}</dd></div>}
              {quality && <div><dt>{RADIO_MESSAGES.qualityLabel}</dt><dd>{quality}</dd></div>}
              {homepage && (
                <div>
                  <dt>{RADIO_MESSAGES.websiteLabel}</dt>
                  <dd>
                    <a href={homepage} target="_blank" rel="noopener noreferrer">{station?.homepage}</a>
                  </dd>
                </div>
              )}
              {streamUrl && <div><dt>{RADIO_MESSAGES.streamLabel}</dt><dd>{streamUrl}</dd></div>}
            </dl>
          </div>
        </article>
      )}
    </section>
  );
}
