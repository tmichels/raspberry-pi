import { useCallback, useEffect, useRef, useState } from 'react';
import { getUsername, logout } from './auth';
import JournalLogView from './JournalLogView';
import { JOURNAL_LOG_MESSAGES } from './journalLogMessages';

export default function App() {
  const [status, setStatus] = useState('');
  const [showLogs, setShowLogs] = useState(false);
  const logButtonRef = useRef<HTMLButtonElement>(null);
  const hasPushedHistoryRef = useRef(false);
  const shouldRestoreFocusRef = useRef(false);

  useEffect(() => {
    function handlePopState() {
      if (hasPushedHistoryRef.current) {
        hasPushedHistoryRef.current = false;
        shouldRestoreFocusRef.current = true;
        setShowLogs(false);
      }
    }

    window.addEventListener('popstate', handlePopState);
    return () => {
      window.removeEventListener('popstate', handlePopState);
    };
  }, []);

  useEffect(() => {
    if (!showLogs && shouldRestoreFocusRef.current) {
      shouldRestoreFocusRef.current = false;
      logButtonRef.current?.focus();
    }
  }, [showLogs]);

  async function handleLogout() {
    try {
      await logout();
    } catch (error) {
      setStatus(`Uitloggen mislukt: ${error instanceof Error ? error.message : String(error)}`);
    }
  }

  function handleOpenLogs() {
    window.history.pushState({ view: 'journal-logs' }, '', window.location.href);
    hasPushedHistoryRef.current = true;
    setShowLogs(true);
  }

  const handleBackFromLogs = useCallback(() => {
    if (hasPushedHistoryRef.current) {
      window.history.back();
      return;
    }
    shouldRestoreFocusRef.current = true;
    setShowLogs(false);
  }, []);

  if (showLogs) {
    return <JournalLogView onBack={handleBackFromLogs} />;
  }

  return (
    <main className="home-screen">
      <section className="home-section" aria-labelledby="music-heading">
        <h2 id="music-heading">Muziek</h2>
        <div className="music-actions">
          <a className="home-link" href="/stream">Stream</a>
          <a className="home-link" href="/denon">Denon</a>
        </div>
      </section>
      <section className="home-section" aria-labelledby="system-heading">
        <h2 id="system-heading">Systeem</h2>
        <button ref={logButtonRef} type="button" onClick={handleOpenLogs}>
          {JOURNAL_LOG_MESSAGES.openButton}
        </button>
      </section>
      <section className="home-account" aria-labelledby="account-heading">
        <div className="account-heading">
          <h2 id="account-heading">Account</h2>
          <p className="home-user">Ingelogd als {getUsername()}.</p>
        </div>
        <div className="account-actions">
          <button type="button" onClick={handleLogout}>Uitloggen</button>
        </div>
        <p className="status" role="status" aria-live="polite">{status}</p>
      </section>
    </main>
  );
}
