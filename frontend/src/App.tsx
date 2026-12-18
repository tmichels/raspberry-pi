import { useCallback, useEffect, useRef, useState } from 'react';
import { getUsername, logout } from './auth';
import JournalLogView from './JournalLogView';
import { JOURNAL_LOG_MESSAGES } from './journalLogMessages';
import RadioView from './RadioView';
import { RADIO_MESSAGES } from './radioMessages';

export default function App() {
  const [status, setStatus] = useState('');
  const [activeView, setActiveView] = useState<'home' | 'logs' | 'radio'>('home');
  const logButtonRef = useRef<HTMLButtonElement>(null);
  const radioButtonRef = useRef<HTMLButtonElement>(null);
  const hasPushedHistoryRef = useRef(false);
  const shouldRestoreFocusRef = useRef<'logs' | 'radio' | null>(null);

  useEffect(() => {
    function handlePopState() {
      if (hasPushedHistoryRef.current) {
        hasPushedHistoryRef.current = false;
        shouldRestoreFocusRef.current = activeView === 'logs' || activeView === 'radio' ? activeView : null;
        setActiveView('home');
      }
    }

    window.addEventListener('popstate', handlePopState);
    return () => {
      window.removeEventListener('popstate', handlePopState);
    };
  }, [activeView]);

  useEffect(() => {
    if (activeView === 'home' && shouldRestoreFocusRef.current) {
      const view = shouldRestoreFocusRef.current;
      shouldRestoreFocusRef.current = null;
      (view === 'logs' ? logButtonRef : radioButtonRef).current?.focus();
    }
  }, [activeView]);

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
    setActiveView('logs');
  }

  function handleOpenRadio() {
    window.history.pushState({ view: 'radio' }, '', window.location.href);
    hasPushedHistoryRef.current = true;
    setActiveView('radio');
  }

  const handleBack = useCallback(() => {
    if (hasPushedHistoryRef.current) {
      window.history.back();
      return;
    }
    const view = activeView;
    shouldRestoreFocusRef.current = view === 'logs' || view === 'radio' ? view : null;
    setActiveView('home');
  }, [activeView]);

  if (activeView === 'logs') {
    return <JournalLogView onBack={handleBack} />;
  }
  if (activeView === 'radio') {
    return <RadioView onBack={handleBack} />;
  }

  return (
    <main className="home-screen">
      <section className="home-section" aria-labelledby="music-heading">
        <h2 id="music-heading">Muziek</h2>
        <div className="music-actions">
          <a className="home-link" href="/stream">Stream</a>
          <a className="home-link" href="/denon">Denon</a>
          <button ref={radioButtonRef} type="button" onClick={handleOpenRadio}>
            {RADIO_MESSAGES.openButton}
          </button>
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
