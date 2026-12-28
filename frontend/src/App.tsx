import { useCallback, useEffect, useRef, useState } from 'react';
import { getUsername, logout } from './auth';
import JournalLogView from './JournalLogView';
import { JOURNAL_LOG_SOURCES } from './journalLogMessages';
import RadioView from './RadioView';
import { RADIO_MESSAGES } from './radioMessages';

type DetailView = keyof typeof JOURNAL_LOG_SOURCES | 'radio';

export default function App() {
  const [status, setStatus] = useState('');
  const [activeView, setActiveView] = useState<'home' | DetailView>('home');
  const logButtonRef = useRef<HTMLButtonElement>(null);
  const cdRipButtonRef = useRef<HTMLButtonElement>(null);
  const radioButtonRef = useRef<HTMLButtonElement>(null);
  const hasPushedHistoryRef = useRef(false);
  const shouldRestoreFocusRef = useRef<DetailView | null>(null);

  useEffect(() => {
    function handlePopState() {
      if (hasPushedHistoryRef.current) {
        hasPushedHistoryRef.current = false;
        shouldRestoreFocusRef.current = activeView === 'home' ? null : activeView;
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
      const buttons = { 'journal-logs': logButtonRef, 'cd-rip': cdRipButtonRef, radio: radioButtonRef };
      buttons[view].current?.focus();
    }
  }, [activeView]);

  async function handleLogout() {
    try {
      await logout();
    } catch (error) {
      setStatus(`Uitloggen mislukt: ${error instanceof Error ? error.message : String(error)}`);
    }
  }

  function handleOpenView(view: DetailView) {
    window.history.pushState({ view }, '', window.location.href);
    hasPushedHistoryRef.current = true;
    setActiveView(view);
  }

  const handleBack = useCallback(() => {
    if (hasPushedHistoryRef.current) {
      window.history.back();
      return;
    }
    shouldRestoreFocusRef.current = activeView === 'home' ? null : activeView;
    setActiveView('home');
  }, [activeView]);

  if (activeView === 'radio') {
    return <RadioView onBack={handleBack} />;
  }
  if (activeView !== 'home') {
    return <JournalLogView source={activeView} onBack={handleBack} />;
  }

  return (
    <main className="home-screen">
      <section className="home-section" aria-labelledby="music-heading">
        <h2 id="music-heading">Muziek</h2>
        <div className="home-actions">
          <a className="home-link" href="/stream"><span>Stream</span><img className="home-icon" src="/icons/stream.svg" alt="" aria-hidden="true" /></a>
          <a className="home-link" href="/denon"><span>Denon</span><img className="home-icon" src="/icons/denon.svg" alt="" aria-hidden="true" /></a>
          <button ref={radioButtonRef} type="button" onClick={() => handleOpenView('radio')}>
            <span>{RADIO_MESSAGES.openButton}</span>
            <img className="home-icon" src="/icons/radio.svg" alt="" aria-hidden="true" />
          </button>
        </div>
      </section>
      <section className="home-section" aria-labelledby="system-heading">
        <h2 id="system-heading">Systeem</h2>
        <div className="home-actions">
          <a className="home-link" href="https://thomasmichels.nl/gitlab/thomas/raspberry-pi"><span>GitLab</span><img className="home-icon" src="/icons/gitlab.svg" alt="" aria-hidden="true" /></a>
          <button ref={logButtonRef} type="button" onClick={() => handleOpenView('journal-logs')}>
            <span>{JOURNAL_LOG_SOURCES['journal-logs'].openButton}</span>
            <img className="home-icon" src="/icons/tomtom-sync-log.svg" alt="" aria-hidden="true" />
          </button>
          <button ref={cdRipButtonRef} type="button" onClick={() => handleOpenView('cd-rip')}>
            <span>{JOURNAL_LOG_SOURCES['cd-rip'].openButton}</span>
            <img className="home-icon" src="/icons/cd-rip-log.svg" alt="" aria-hidden="true" />
          </button>
        </div>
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
