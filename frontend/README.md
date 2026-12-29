# Raspberry Pi frontend

React/TypeScript-applicatie met Vite.
Access tokens blijven in het geheugen en worden voor API-verzoeken zo nodig
vernieuwd. De clientconfiguratie staat in de
[Keycloak-handleiding](../keycloak/README.md).

## Lokaal starten

Vereist Node.js 26 LTS met npm en een draaiende backend.

`frontend/.env` bevat de adressen voor backend en radio voor lokaal
ontwikkelen. Vite leest dit bestand automatisch; `RADIO_URL` is standaard
`http://127.0.0.1:8082`. Draait de radio-app lokaal (bijv. vanuit IntelliJ)
op een andere poort, overschrijf dan `RADIO_URL` in `frontend/.env.local`.
Gebruik in IntelliJ een npm-runconfiguratie voor `dev`, met `frontend` als
werkmap.

```sh
npm install
npm run dev
```

Open `http://localhost:5173`; je wordt doorgestuurd naar Keycloak.
De Keycloak-URL staat vast in `src/auth.ts` en is in elke omgeving hetzelfde.
Na het inloggen kun je onder **Muziek** Radio openen om een willekeurig
station af te spelen, te stoppen of de actuele status te bekijken.
Het radioscherm haalt de geconfigureerde stations op via
`GET /radio/api/radio/stations`. Onder **Radiostations** staat eerst de knop
**Willekeurig**, met daaronder de geconfigureerde stations naast elkaar.
Een klik verstuurt de bijbehorende URL als JSON (`{"url":"…"}`) naar
`POST /radio/api/radio/play-url`. Beide verzoeken gebruiken het access token.
Onder **Systeem** open je **TomTom Sync Log** of **CD-Rip Log** om de
journalregels van de bijbehorende Pi-service live te volgen.

De frontend gebruikt PKCE (*Proof Key for Code Exchange*) bij het inloggen.
De browser maakt voor elke login een willekeurige code en stuurt eerst alleen
de hash daarvan naar Keycloak. Bij het inwisselen van de ontvangen
autorisatiecode voor tokens moet hij de oorspronkelijke code meesturen.
Daardoor kan iemand die alleen de autorisatiecode onderschept deze niet
zelf inwisselen. Een client secret in de frontend is hiervoor niet nodig.

De Keycloak-library gebruikt hiervoor de Web Crypto API van de browser.
Die is alleen beschikbaar in een *secure context*: HTTPS, of HTTP op
localhost voor lokale ontwikkeling.

## Deployen met Podman Compose

De frontend draait als rootless Compose-service `pi-frontend`. Compose bouwt
de container en verbindt die met de backend op het interne netwerk. Alleen
`127.0.0.1:8081` wordt op de Pi gepubliceerd; de HTTPS-proxy bereikt de
frontend daar en biedt hem aan op `https://thomasmichels.nl`. Start of
bouw de services volgens de
[root-README](../README.md#applicaties-starten-met-podman-compose).
Configureer de redirect-, logout- en web-originwaarden in Keycloak volgens
de [Keycloak-handleiding](../keycloak/README.md).

## Build en tests

```sh
npm test
npm run build
BACKEND_URL=http://127.0.0.1:8080 RADIO_URL=http://127.0.0.1:8082 npm run preview
```

De build controleert TypeScript en schrijft naar `dist`.
De preview is bereikbaar op `http://localhost:4173`.
