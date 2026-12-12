# Specificatie: radio-applicatie

## Doel en scope

Dit document specificeert een nieuwe, zelfstandige Spring Boot-applicatie in
`radio/` die de functionaliteit van `radio/radio.sh` overneemt: een willekeurig
internetradiostation kiezen via de Radio Browser-API, dit afspelen en de titel
van het lopende programma tonen. De applicatie biedt hiervoor een beveiligde
REST-API en draait in een eigen container.

De applicatie is niet afhankelijk van andere programma's in deze repository
(backend, frontend, MPD, proxy). Alleen Keycloak wordt als externe
authenticatieserver gebruikt. Een frontend, favorieten, zoeken op naam/land,
volumeregeling en opslag van gegevens vallen buiten deze scope.

## Gedrag van het huidige script

`radio.sh` blijft ook na oplevering behouden als referentie. De applicatie
roept het script niet aan en heeft het niet nodig om te draaien.

| Stap in `radio.sh` | Equivalent in de applicatie |
|---|---|
| Willekeurig station zoeken | `GET /json/stations/search?order=random&limit=1&hidebroken=true` via Spring `RestClient`. |
| Toon `naam \| landcode languagecodes \| homepage` | Gegevens in de API-response en een INFO-logregel in hetzelfde formaat. |
| Start `mocp -S` als de server niet draait | Start `mpv` als het proces niet draait. |
| `mocp -l <url>` | IPC-commando `loadfile <url> replace`. |
| Wacht tot status `PLAY` | Wacht tot mpv daadwerkelijk afspeelt. |
| `mocp -Q %title` | IPC-property `media-title`. |

## Techniek

- Java 27, Spring Boot (zelfde versie als `backend/`), Maven, Lombok waar
  nuttig en records voor DTO's en configuratie.
  Gebruik dezelfde `org.springframework.boot:spring-boot-starter-parent`
  versie `4.1.2` als `backend/pom.xml`.
- Maven-project in `radio/` met `groupId` `nl.pi`, `artifactId` `radio` en
  basispackage `nl.pi.radio`.
- Dependencies: exact de Spring Boot-starternamen zoals in `backend/pom.xml`:
  `spring-boot-starter-webmvc`,
  `spring-boot-starter-security-oauth2-resource-server`, Lombok,
  `spring-boot-starter-webmvc-test` en
  `spring-boot-starter-security-test` voor tests, plus
  `springdoc-openapi-starter-webmvc-ui` versie `3.2.0`. Jackson wordt via
  Spring Boot aangeboden. Gebruik voor Lombok en het Java 27-testproces de
  Maven-configuratie uit `backend/pom.xml` als uitgangspunt.
- Geen database of persistence: de huidige status staat alleen in het geheugen.
- Speler: **mpv**, als extern proces aangestuurd via de JSON-IPC-socket
  (Unix domain socket via `java.nio.channels.SocketChannel` en
  `UnixDomainSocketAddress`). Er wordt geen mocp gebruikt.

## Architectuur

| Package | Klasse | Verantwoordelijkheid |
|---|---|---|
| `controllers` | `RadioController` | REST-endpoints, vertaling naar DTO's. |
| `services` | `RadioService` | Vraagt een station op, start/stopt afspelen en bepaalt de status. |
| `services` | `MpvPlayer` | Start en bewaakt het mpv-proces en verstuurt IPC-commando's. |
| `repositories` | `StationRepository` | Haalt een station op via de Radio Browser-API. |
| `config` | `RadioProperties`, `SecurityConfig` | Configuratie en beveiliging. |
| `models` | `RadioBrowserStation` | Record voor het JSON-responsemodel van Radio Browser. |
| `models` | `Station` | Eigen API-model met alle Radio Browser-velden; bevat geen mpv-status. |
| `models` | `RadioStatus` | Uitgaand statusobject met `state`, `station` en `title`. |

- Constructor-injectie; `StationRepository` kiest een van de ontdekte
  API-servers willekeurig, met een vaste keuze in tests.
- `RadioService` kent geen HTTP- of mpv-details; deze zitten in de controller
  respectievelijk `MpvPlayer`.
- Er is één speler per applicatie. Een nieuw play- of stopverzoek breekt een
  lopende afspeelpoging af; zie [Verwerkingsflow](#verwerkingsflow).

## Configuratie

`RadioProperties` is een record met prefix `radio`, in te stellen via
`application.properties` of environment variabelen:

| Property | Standaard | Betekenis |
|---|---|---|
| `radio.browser.discovery-host` | `all.api.radio-browser.info` | DNS-hostnaam voor ontdekking van beschikbare Radio Browser-servers. |
| `radio.browser.user-agent` | `pi-radio/0.0.1` | User-Agent-header, door Radio Browser aangeraden. |
| `radio.mpv.executable` | `mpv` | Pad naar mpv. |
| `radio.mpv.socket-path` | `/tmp/mpv-radio.sock` | Pad van de IPC-socket. |
| `radio.mpv.audio-device` | leeg | Waarde voor `--audio-device`; leeg betekent mpv-standaard. |
| `radio.mpv.start-timeout` | `5s` | Maximale wachttijd per gekozen station tot het speelt. |

Beveiliging gebruikt dezelfde instellingen als de backend:
`spring.security.oauth2.resourceserver.jwt.issuer-uri=https://login.thomasmichels.nl/realms/donna`
en `spring.security.oauth2.resourceserver.jwt.audiences=pi`.

## Radio Browser-API

```http
GET https://{server}/json/stations/search?order=random&limit=1&hidebroken=true
User-Agent: {user-agent}
```

Ontdek vóór de aanvraag de beschikbare servers via DNS-lookup van
`radio.browser.discovery-host`. Voer voor de gevonden IP-adressen reverse-DNS
lookups uit en gebruik de gevonden hostnamen voor HTTPS. Randomiseer de
serverlijst en probeer de servers in die volgorde. Als een aanvraag mislukt,
probeer de volgende server; gebruik geen vast ingestelde server zoals `de1`.
De API kiest met `order=random` een willekeurig station, zodat de applicatie
geen willekeurige offset hoeft te berekenen. De response is een JSON-array; het
eerste element wordt gebruikt. Een lege array betekent dat er geen station
beschikbaar is en wordt als fout teruggegeven. Leg alle velden van het
Radio Browser-station vast, ook velden die nu nog niet door de interface
worden getoond.

### Radio Browser-responsemodel

Radio Browser levert zelf geen officieel OpenAPI-contract voor deze API.

- Definieer `RadioBrowserStation` als een handgeschreven Java-record in
  `nl.pi.radio.models`; er is geen lokaal OpenAPI-contract of
  OpenAPI Generator-plugin voor de externe API nodig.
- Map alle hieronder vermelde responsevelden met Jackson `@JsonProperty`
  expliciet naar recordcomponenten in camelCase. Velden die ontbreken of door
  Radio Browser als `null` worden teruggegeven blijven nullable; behoud ook
  tijdstempels als strings.
- De Java-typen voor numerieke velden zijn `Integer` voor gehele waarden en
  `Double` voor geografische waarden; `has_extended_info` is `Boolean`.
- `Station` in de eigen API-response bevat dezelfde velden en waarden in
  camelCase, ook als de interface ze nog niet toont. Voeg daarnaast de
  mpv-programmatitel toe als `title` op het buitenste responseobject.
- `url_resolved` wordt intern doorgegeven als de stream-URL in de eigen API en
  aan mpv. `url` blijft ook als apart veld beschikbaar.
- De `RestClient` verzorgt de HTTP-aanroep en dynamische
  serverontdekking/failover. De OpenAPI-documentatie van de eigen REST-API
  blijft ongewijzigd.
- Definieer `Station` als handgeschreven Java-record in
  `nl.pi.radio.models`. Gebruik exact dezelfde recordcomponenten, Java-types
  en camelCase-namen als in `RadioBrowserStation`; radio-naamspecifieke velden
  worden dus niet verkort in het eigen API-model.
- Definieer `RadioStatus` als Java-record in `nl.pi.radio.models` met:
  `RadioState state`, `Station station` en `String title`. `RadioState` is een
  enum met `STOPPED`, `LOADING` en `PLAYING`. Records scheiden daarmee de
  externe Radio Browser-response van de eigen REST-API en staan daarnaast
  slechts in-memory gebruik toe zonder verplichte database.
- Map bij een stationkeuze `RadioBrowserStation` naar `Station`. Gebruik bij
  ontbrekende velden `null`; zet numerieke, geografische en booleanvelden niet
  onnodig om naar null-waardige of pseudo-lege waarden.

| Radio Browser-veld | Recordcomponent | Java-type |
|---|---|---|
| `changeuuid` | `changeUuid` | `String` |
| `stationuuid` | `stationUuid` | `String` |
| `serveruuid` | `serverUuid` | `String` |
| `name` | `name` | `String` |
| `url` | `url` | `String` |
| `url_resolved` | `urlResolved` | `String` |
| `homepage` | `homepage` | `String` |
| `favicon` | `favicon` | `String` |
| `tags` | `tags` | `String` |
| `country` | `country` | `String` |
| `countrycode` | `countryCode` | `String` |
| `iso_3166_2` | `iso31662` | `String` |
| `state` | `state` | `String` |
| `language` | `language` | `String` |
| `languagecodes` | `languageCodes` | `String` |
| `votes` | `votes` | `Integer` |
| `lastchangetime` | `lastChangeTime` | `String` |
| `lastchangetime_iso8601` | `lastChangeTimeIso8601` | `String` |
| `codec` | `codec` | `String` |
| `bitrate` | `bitrate` | `Integer` |
| `hls` | `hls` | `Integer` |
| `lastcheckok` | `lastCheckOk` | `Integer` |
| `lastchecktime` | `lastCheckTime` | `String` |
| `lastchecktime_iso8601` | `lastCheckTimeIso8601` | `String` |
| `lastcheckoktime` | `lastCheckOkTime` | `String` |
| `lastcheckoktime_iso8601` | `lastCheckOkTimeIso8601` | `String` |
| `lastlocalchecktime` | `lastLocalCheckTime` | `String` |
| `lastlocalchecktime_iso8601` | `lastLocalCheckTimeIso8601` | `String` |
| `clicktimestamp` | `clickTimestamp` | `String` |
| `clicktimestamp_iso8601` | `clickTimestampIso8601` | `String` |
| `clickcount` | `clickCount` | `Integer` |
| `clicktrend` | `clickTrend` | `Integer` |
| `ssl_error` | `sslError` | `Integer` |
| `geo_lat` | `geoLat` | `Double` |
| `geo_long` | `geoLong` | `Double` |
| `geo_distance` | `geoDistance` | `Double` |
| `has_extended_info` | `hasExtendedInfo` | `Boolean` |

## Speler (mpv)

- `MpvPlayer` start mpv bij het eerste afspeelverzoek als het proces nog niet
  draait (equivalent van `mocp -S`), met:
  `mpv --idle=yes --no-video --no-terminal --input-ipc-server=<socket-path> [--audio-device=<audio-device>]`.
- Na het starten wacht `MpvPlayer` tot de socket bereikbaar is.
- Commando's en properties via IPC (één JSON-bericht per regel):

| Actie | IPC-bericht |
|---|---|
| Station laden | `{"command":["loadfile","<url>","replace"]}` |
| Stoppen | `{"command":["stop"]}` |
| Speelt het af? | `{"command":["get_property","core-idle"]}` → `false` betekent afspelen |
| Is de speler leeg? | `{"command":["get_property","idle-active"]}` |
| Programmatitel | `{"command":["get_property","media-title"]}` |

- Als `media-title` ontbreekt, `null` is of een lege of uitsluitend uit
  witruimte bestaande string bevat, wordt in `RadioStatus.title` `null`
  teruggegeven. Een normaal niet-leeg resultaat wordt zonder extra transformatie
  behouden. Bij `STOPPED` en `LOADING` wordt nooit een titel opgevraagd en blijft
  `title` `null`.
- Wachten tot het station speelt (equivalent van de `while`-lus in het script):
  controleer elke seconde `core-idle`, tot `false` of tot `start-timeout`
  verstreken is.
- Als het station na vijf seconden nog niet speelt, stop deze laadpoging en
  kies een ander willekeurig station. Probeer maximaal vijf stations per
  afspeelverzoek, inclusief het eerste station. Zodra een station speelt,
  worden geen verdere stations geprobeerd.
- Speelt ook het vijfde station niet binnen vijf seconden, stop de laatste
  laadpoging en geef een fout terug. De speler blijft daarna `STOPPED`; een
  mislukte poging mag niet later alsnog gaan afspelen.
- Als het mpv-proces onverwacht stopt, log dit en zet de status op `STOPPED`,
  met `station` en `title` op `null`. Herstart mpv niet automatisch en hervat
  het vorige station niet. Start mpv pas bij een nieuw afspeelverzoek; status
  opvragen of stoppen start geen nieuw proces.
- Bij het afsluiten van de applicatie wordt het mpv-proces beëindigd.

## REST-API

Alle endpoints staan onder `/api/radio` en vereisen een Keycloak bearer
access token. Swagger UI (`/api/swagger-ui.html`) en de OpenAPI-specificatie
(`/api/v3/api-docs`) zijn zonder login bereikbaar, net als in de backend.

### `POST /api/radio/play`

Kiest een willekeurig station, stopt een eventueel lopend station, start het
nieuwe station en wacht maximaal vijf seconden per station tot het speelt.
Zo nodig wordt een ander station gekozen, met maximaal vijf stations per
verzoek. Alleen zodra een station speelt volgt HTTP 200:

```json
{
  "state": "PLAYING",
  "station": {
    "name": "Radio 1",
    "countryCode": "NL",
    "languageCodes": "nl",
    "homepage": "https://www.nporadio1.nl",
    "url": "https://icecast.omroep.nl/radio1-bb-mp3"
  },
  "title": "NOS Journaal"
}
```

Dit is een verkort voorbeeld: `station` bevat alle velden uit de tabel onder
[Radio Browser-responsemodel](#radio-browser-responsemodel), ook als een veld
`null` is of nog niet door de interface wordt gebruikt.

### `POST /api/radio/stop`

Stopt het afspelen. Response HTTP 204. Stoppen terwijl niets speelt is geen fout.

### `GET /api/radio/status`

Response HTTP 200 met dezelfde structuur als bij `play`. `title` wordt bij
iedere aanvraag opnieuw bij mpv opgevraagd, zodat een gewijzigde
programmatitel zichtbaar is.

| `state` | Betekenis | `station` en `title` |
|---|---|---|
| `STOPPED` | Er speelt niets. | `null` |
| `LOADING` | Een play-verzoek loopt, er speelt nog niets. | `station` gevuld zodra een poging een station heeft, anders `null`; `title` `null` |
| `PLAYING` | Station speelt. | `station` gevuld; `title` bevat de actuele mpv-media-titel als mpv een niet-lege titel levert, anders `null` |

### Beveiliging

Een stateless OAuth 2.0 Resource Server, gelijk aan `backend/`: CSRF uit,
geen sessies. Ontbrekende, verlopen of ongeldige tokens geven HTTP 401
zonder dat er iets wordt afgespeeld of gestopt.

## Verwerkingsflow

Alle verzoeken worden synchroon verwerkt: de client krijgt pas een response
als de hieronder beschreven stappen klaar zijn. Er is geen streaming of
tussentijdse response.

### `POST /api/radio/play`

1. Spring Security valideert het bearer token. Bij een ongeldig of ontbrekend
   token volgt direct HTTP 401; er gebeurt verder niets.
2. `RadioController` roept `RadioService.play()` aan.
3. `RadioService` breekt een eventueel lopende afspeelpoging van een eerder
   play-verzoek af; dat eerdere verzoek krijgt HTTP 409 (zie
   [Gelijktijdige verzoeken](#gelijktijdige-verzoeken)).
4. Als er een station speelt, stuurt `MpvPlayer` `stop`. De status wordt
   `LOADING`, zonder station.
5. `MpvPlayer` start mpv als het proces niet draait en wacht tot de
   IPC-socket bereikbaar is.
6. Per poging (maximaal vijf):
   1. `StationRepository` ontdekt de servers via DNS, probeert ze in
      willekeurige volgorde en haalt één willekeurig station op.
   2. Het station wordt als huidig station vastgelegd (status `LOADING`) en
      gelogd in het formaat `naam | landcode languagecodes | homepage`.
   3. `MpvPlayer` stuurt `loadfile <url_resolved> replace`.
   4. `MpvPlayer` vraagt elke seconde `core-idle` op, maximaal vijf seconden.
   5. Speelt het station: ga naar stap 7. Zo niet: stuur `stop`, log de
      mislukte poging en start de volgende poging.
   6. Een herkende fout bij het openen van de geluidskaart beëindigt het
      verzoek direct (zie [Foutafhandeling](#foutafhandeling)).
7. Het station speelt: de status wordt `PLAYING`. `MpvPlayer` vraagt
   `media-title` op.
8. De controller geeft HTTP 200 terug met `state` `PLAYING`, het volledige
   `station` en `title`.

Mislukt het verzoek, dan stuurt `MpvPlayer` `stop` (als mpv draait), wordt
de status `STOPPED` en het huidige station gewist, en volgt een foutresponse.

Mogelijke responses van `play`:

| Situatie | HTTP | Body | Status daarna |
|---|---|---|---|
| Een station speelt binnen een van de vijf pogingen | 200 | `state` `PLAYING`, volledig `station` en `title` | `PLAYING` |
| Vijf pogingen zonder afspelen | 500 | Problem Detail, `detail`: "Vijf stations geprobeerd, geen enkele speelt." | `STOPPED` |
| Geluidskaart bezet | 500 | Problem Detail, `detail`: "Geluidskaart is niet beschikbaar." | `STOPPED` |
| Afgebroken door een nieuw play- of stopverzoek | 409 | Problem Detail, `detail`: "Afspeelverzoek is afgebroken." | Bepaald door het nieuwe verzoek |
| Radio Browser of mpv onverwacht niet bereikbaar | 500 | Problem Detail van Spring, zonder interne details | `STOPPED` |
| Ontbrekend of ongeldig token | 401 | Leeg | Ongewijzigd |

Foutresponses gebruiken het Problem Detail-formaat (RFC 9457,
`Content-Type: application/problem+json`) via
`spring.mvc.problemdetails.enabled=true`, met de velden `type`, `title`,
`status`, `detail` en `instance`. Een foutresponse bevat nooit een station of
titel. Voorbeeld na vijf mislukte pogingen:

```json
{
  "type": "about:blank",
  "title": "Internal Server Error",
  "status": 500,
  "detail": "Vijf stations geprobeerd, geen enkele speelt.",
  "instance": "/api/radio/play"
}
```

### `POST /api/radio/stop`

1. Tokenvalidatie zoals bij play.
2. Een lopende afspeelpoging wordt afgebroken; dat play-verzoek krijgt
   HTTP 409.
3. Als mpv draait, stuurt `MpvPlayer` `stop`. Het mpv-proces blijft draaien.
   Draait mpv niet, dan wordt het niet gestart.
4. De status wordt `STOPPED` en het huidige station wordt gewist.
5. HTTP 204 zonder body.

### `GET /api/radio/status`

1. Tokenvalidatie zoals bij play.
2. `RadioService` leest de in-memory status en het huidige station. Dit
   wacht niet op een lopende afspeelpoging.
3. Bij `PLAYING` vraagt `MpvPlayer` direct `media-title` op. Bij `STOPPED`
   en `LOADING` wordt mpv niet aangesproken.
4. Als het mpv-proces onverwacht gestopt is, wordt de status `STOPPED`.
5. HTTP 200 met `state`, `station` en `title` volgens de tabel onder
   [`GET /api/radio/status`](#get-apiradiostatus).

### Gelijktijdige verzoeken

| Lopend | Nieuw verzoek | Gevolg |
|---|---|---|
| play | play | Het lopende verzoek wordt afgebroken en krijgt HTTP 409; het nieuwe verzoek gaat verder vanaf stap 4. |
| play | stop | Het lopende verzoek wordt afgebroken en krijgt HTTP 409; stop geeft HTTP 204. |
| play | status | Status geeft direct `LOADING` met het station van de huidige poging. |

Een afgebroken poging mag daarna geen mpv-commando's meer versturen en de
status niet meer wijzigen.

## Foutafhandeling

Conform de ontwikkelrichtlijnen wordt foutafhandeling beperkt gehouden.
Alleen het volgende is vereist; statuscodes en responsebodies staan in de
tabel onder [`POST /api/radio/play`](#post-apiradioplay-1) bij de verwerkingsflow.

- Een play-verzoek dat wordt afgebroken door een nieuw play- of stopverzoek
  geeft HTTP 409 met een melding dat het verzoek is afgebroken.
- Een onverwachte fout (Radio Browser of mpv niet bereikbaar) geeft HTTP 500
  via de standaardafhandeling van Spring; de oorzaak wordt gelogd.
- Als geen van de maximaal vijf gekozen stations binnen de wachttijd speelt,
  geeft het afspeelverzoek HTTP 500 met een melding dat vijf stations zijn
  geprobeerd zonder succesvol afspelen. Log de mislukte pogingen.
- Als de geluidskaart bezet is, geeft het afspeelverzoek HTTP 500 met een
  melding dat de geluidskaart niet beschikbaar is en log de oorzaak. De gebruiker zorgt zelf dat deze vrij is.
  De applicatie bedient of stopt MPD en andere audiosoftware niet en gebruikt
  geen dmix of PipeWire.
  Een herkende fout bij het openen van de geluidskaart beëindigt het verzoek
  direct; een ander station proberen lost deze fout niet op.

## Container en deployment

- `radio/Containerfile` volgt de opzet van `backend/Containerfile`:
  build-stage `maven:3-eclipse-temurin-27`, runtime-stage
  `eclipse-temurin:27-jre` met het pakket `mpv` (zonder aanbevolen pakketten),
  tijdzone Europe/Amsterdam en een niet-rootgebruiker.
- `radio/compose.yaml` is een eigen Compose-bestand, los van de root
  `compose.yaml` en zonder het netwerk `pi-app`:
  - service en container `pi-radio`, image `localhost/pi-radio`;
  - `devices: ["/dev/snd:/dev/snd"]` en `group_add: ["keep-groups"]` zodat de
    containergebruiker de geluidskaart via de groep `audio` mag gebruiken;
  - `extra_hosts: login.thomasmichels.nl:host-gateway` voor Keycloak;
  - poort `127.0.0.1:8082:8080`;
  - `restart: unless-stopped`.
- Starten vanuit de repositoryroot: `podman-compose -f radio/compose.yaml up -d --build`.

## Tests

- **Unittests (JUnit 6 + Mockito)** voor `RadioService`: serverkeuze met een
  vaste randombron, volgorde stoppen/laden/wachten,
  statusbepaling voor alle drie de states, en stoppen zonder lopend station.
  Test ook afspelen bij de eerste en vijfde poging, wisselen na vijf seconden,
  geen zesde poging, en stoppen met een fout na vijf mislukte pogingen.
  Test het afbreken van een lopende poging door play en door stop: het
  afgebroken verzoek eindigt met een fout en wijzigt de status daarna niet.
- **`StationRepository`**: met `MockRestServiceServer` de serverontdekking,
  random-volgorde en failover, URL, queryparameters, User-Agent en mapping van
  de velden; lege array als randgeval. Test met Jackson-fixture JSON dat de
  volledige set velden, inclusief nullwaarden en numerieke/booleanvelden,
  correct naar `RadioBrowserStation` en het eigen API-model wordt gemapt.
- **`MpvPlayer`**: met een nep-IPC-server op een tijdelijke Unix-socket de
  verstuurde JSON-berichten en het wachten tot `core-idle` `false` is,
  inclusief verstrijken van `start-timeout`. Test onverwacht procesverlies:
  status `STOPPED`, geen automatische herstart, en een nieuw proces pas bij
  het volgende afspeelverzoek. Test daarnaast `media-title` als niet-lege
  string, als `null`, als lege string en als string met alleen witruimte.
- **`RadioController`**: `@WebMvcTest` voor de JSON-structuur en HTTP-statussen,
  inclusief alle Radio Browser-velden in `station` en `title: null` als mpv geen
  titel beschikbaar heeft.
- **Beveiliging**: HTTP 401 zonder token; Swagger zonder token bereikbaar.
- Testcontainers is niet nodig: er is geen externe infrastructuur die in
  tests moet draaien. Echte audio-uitvoer wordt handmatig op de Pi gecontroleerd.
  Controleer daarbij dat een bezette geluidskaart een fout geeft en andere
  audiosoftware niet wordt gestopt.

## Acceptatiecriteria

| Controle | Normatieve verwijzing |
|---|---|
| `POST /api/radio/play` wacht maximaal vijf seconden per station, probeert maximaal vijf stations en geeft bij succes alle stationvelden en de titel terug; na vijf mislukte pogingen volgt een fout en blijft de speler gestopt. | [REST-API](#rest-api), [Speler (mpv)](#speler-mpv) |
| Opnieuw `play` vervangt het lopende station zonder twee streams tegelijk. | [Speler (mpv)](#speler-mpv) |
| `play` of `stop` tijdens een lopend `play` breekt dat verzoek af met HTTP 409; `status` blijft direct antwoorden. | [Gelijktijdige verzoeken](#gelijktijdige-verzoeken) |
| `status` toont `STOPPED`, `LOADING` en `PLAYING` correct en een actuele titel. | [`GET /api/radio/status`](#get-apiradiostatus) |
| `stop` stopt het geluid, ook bij herhaald aanroepen. | [`POST /api/radio/stop`](#post-apiradiostop) |
| Zonder geldig token geven alle endpoints HTTP 401. | [Beveiliging](#beveiliging) |
| De container speelt geluid af via `/dev/snd` zonder andere services uit deze repository. | [Container en deployment](#container-en-deployment) |

## Documentatie

- De API-documentatie staat primair in de gegenereerde OpenAPI-specificatie.
  Beschrijf endpoints, request- en responsevelden, statussen en foutresponses
  met springdoc-annotaties, zodat ze in Swagger UI zichtbaar zijn.
- `radio/README.md` bevat uitsluitend informatie die niet in de
  OpenAPI-specificatie staat. Wat al in OpenAPI is beschreven, wordt niet in
  de README herhaald; ook installatietips en functionele beschrijvingen horen
  alleen in de README als ze niet in OpenAPI staan.
- De README bestaat vooral uit installatie- en deploymenttips (bouwen, starten
  via Compose, geluidskaart, Keycloak, configuratie) en een korte functionele
  beschrijving van wat de applicatie doet. Verwijs voor endpoints, velden en
  foutresponses naar Swagger UI.
- Vermeld in de README dat `radio.sh` als referentie behouden blijft en niet
  door de applicatie wordt aangeroepen.
- Beschrijf alleen de huidige situatie: geen uitgebreide overwegingen over
  gemaakte keuzes en geen geschiedenis van het ontwikkelproces.
- Voeg een verwijzing naar `radio/README.md` toe aan de lijst
  **Handleidingen** in de root-`README.md`.
