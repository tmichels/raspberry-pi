# Raspberry Pi backend

Een zelfstandige Java/Spring Boot-API voor vaste Linux-acties. Alle endpoints
vereisen een Keycloak bearer access token (behalve Swagger).

## Authenticatie

De backend is een stateless OAuth 2.0 Resource Server. Spring Security
valideert de JWT-handtekening met de publieke sleutels van Keycloak. Zie de
[Keycloak-handleiding](../keycloak/README.md). CSRF is uitgeschakeld omdat
uitsluitend bearer tokens in de Authorization-header worden gebruikt, geen
cookies.

De issuer staat in `src/main/resources/application.properties` en is
`https://login.thomasmichels.nl/realms/donna`. Deze moet exact overeenkomen
met Keycloak's `iss`-claim en vanuit de backend bereikbaar zijn. De
Keycloak-handleiding beschrijft de verplichte audience-mapper voor client
`pi`.

Ontbrekende, verlopen of ongeldige tokens geven HTTP 401 zonder uitvoering van
het commando. React gebruikt de bestaande `/api`-proxy; CORS is niet nodig.

## Deployen met Podman Compose

De backend draait als rootless Compose-service `pi-backend`; de
`compose.yaml` regelt de container, het netwerk, de persistente data en de
verbinding met Keycloak en de frontend. Start of bouw alle services volgens
de [root-README](../README.md#applicaties-starten-met-podman-compose).

## Journallogs

De backend-image bevat `journalctl`. In de runtime-container staat
`PI_JOURNAL_DIRECTORY` standaard op `/pi-journal`, het pad waar Compose de
journals van de Pi deelt. Stel deze environment variabele in op een ander pad
als de journals elders gemount zijn. Als de variabele ontbreekt of leeg is,
gebruikt `journalctl` zijn standaard journal.

Mogelijk heeft de containergebruiker geen rechten om de journal te bekijken.
Voeg in dat geval de Pi-gebruiker toe aan de groep `systemd-journal` met
`sudo usermod -aG systemd-journal thomas`. Vanuit de container kun je de laatste
regels bekijken met
`journalctl --directory=/pi-journal --no-pager -n 100 _SYSTEMD_USER_UNIT=button-listener.service _UID=1000`.

Beide beveiligde endpoints sturen de laatste 100 journalregels en volgen
daarna nieuwe regels via SSE:

| Endpoint | Journalfilter |
| --- | --- |
| `GET /api/commands/journal/button-listener` | `_SYSTEMD_USER_UNIT=button-listener.service _UID=1000` (TomTom Sync Log) |
| `GET /api/commands/journal/cd-rip` | `_SYSTEMD_UNIT=cd-rip.service` (systeemservice op de Pi) |

De endpoints gebruiken `journalctl --no-pager -n 100 -f`. Het
directoryargument wordt alleen toegevoegd als `PI_JOURNAL_DIRECTORY` is
ingesteld. De SSE-events heten `start`, `line`, `exit` en `error`. De client
moet een bearer-token meesturen, bijvoorbeeld via `fetch`. Beide endpoints
delen een limiet van vier gelijktijdige streams; daarna volgt HTTP 503.

## Actie en API

Zie [Swagger UI](https://pi.thomasmichels.nl/api/swagger-ui.html) en de gegenereerde [OpenAPI-specificatie](https://pi.thomasmichels.nl/api/v3/api-docs).
Beide zijn zonder login bereikbaar; voor het uitvoeren van acties is een
bearer access token nodig via **Authorize**.
