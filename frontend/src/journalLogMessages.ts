export const JOURNAL_LOG_MESSAGES = {
  openButton: 'TomTom Sync Log',
  title: 'Button-listener logs',
  backButton: 'Terug',
  stopButton: 'Stoppen',
  reconnectButton: 'Opnieuw verbinden',
  jumpToLatestButton: 'Naar nieuwste',
  outputAriaLabel: 'Button-listener journalregels',

  statusConnecting: 'Verbinden...',
  statusLive: 'Live',
  statusStopped: 'Gestopt',
  emptyStream: 'Nog geen journalregels ontvangen',

  errorSessionExpired: 'Je sessie is verlopen of ongeldig. Herlaad de pagina om opnieuw in te loggen.',
  errorServiceUnavailable: 'Journalstream niet beschikbaar: maximaal aantal verbindingen bereikt. Probeer later opnieuw.',
  errorHttpStatus: (status: number) => `Verbinding met journalstream mislukt (HTTP ${status}).`,
  errorInvalidContentType: 'Onverwacht antwoordtype van de server.',
  errorMissingBody: 'Geen leesbare stream ontvangen van de server.',
  errorNetwork: 'Kan geen verbinding maken met de journalstream.',
  errorDisconnected: 'Verbinding verbroken',
  errorStreamFailed: 'Journalstream mislukt',
  errorProtocol: 'Ongeldig bericht ontvangen van de journalstream.',
  statusExited: (code: number) => `Stream beëindigd (exitcode ${code})`,

  newLinesCount: (count: number) =>
    count === 1 ? '1 nieuwe regel sinds pauzeren' : `${count} nieuwe regels sinds pauzeren`,
  evictedLinesCount: (count: number) =>
    count === 1
      ? '1 oudste regel verwijderd (limiet van 2.000 regels bereikt)'
      : `${count} oudste regels verwijderd (limiet van 2.000 regels bereikt)`,
} as const;
