# Implementatieplan: radio-applicatie

Dit plan werkt de [specificatie](SPECS-radio.md) uit voor een zelfstandige
applicatie in `radio/`. De specificatie bepaalt het gewenste gedrag. Laat
`radio.sh` en de bestaande services ongewijzigd.

## 1. Vastgelegde keuzes en voorbereidingscheck

| Onderwerp | Vastgelegde keuze |
|---|---|
| Time-outs | Alle limieten zijn configureerbaar: standaard `45s` totaal voor `play`, `5s` per station vanaf `loadfile`, `5s` per DNS-ontdekking, HTTPS-aanvraag en mpv-opstart, en `2s` per overig IPC-commando. Poll direct na bevestiging van `loadfile` en vervolgens elke seconde, binnen de deadline. |
| Server- en stationkeuze | Ontdubbel serverhostnamen. Probeer de volgende server bij een mislukte aanvraag, lege array of onbruikbare `urlResolved`; gebruik `url` niet als fallback. Een herhaald station telt als gewone afspeelpoging. |
| mpv en audio | Beëindig alleen het eigen mpv-proces als `stop` niet wordt bevestigd. Geef in dat geval bij `stop` pas HTTP 204 als het proces weg is. Bij `play` telt elke fout, ook een niet-bevestigde `stop` of een bezette geluidskaart, als gewone mislukte poging. Geen aparte afhandeling voor een bestaand socketpad. |
| Status na succes | Geen aparte afhandeling voor een stream die eindigt terwijl mpv blijft draaien, voor onverwacht procesverlies of voor een IPC-fout bij titelopvraging. Een lege of ontbrekende titel blijft `null`. |
| Gelijktijdigheid | Eén gebruiker: gelijktijdige verzoeken worden niet gecoördineerd en mogen onvoorspelbaar gedrag geven. |

Controleer vroeg op de Pi of de voorgeschreven Java 27-images voor de
doelarchitectuur beschikbaar zijn, of de niet-rootcontainer toegang tot
`/dev/snd` krijgt en of Keycloak via `host-gateway` bereikbaar is zonder de
andere services uit de repository. Leg een afwijking van de specs eerst voor.

## 2. Maven-project, configuratie en modellen

Maak `radio/pom.xml`, de Spring Boot-hoofdklasse in `nl.pi.radio` en
`application.properties`. Neem de Spring Boot-, springdoc- en testdependencies
uit de specs over. Bind `RadioProperties` aan prefix `radio` met de opgegeven
defaults. Gebruik de lokaal geïnstalleerde Java 27 en Maven.

Maak de records `Station` en `RadioStatus`, plus de enum `RadioState`.
`Station` leest de snake_case-velden van Radio Browser in via `@JsonAlias` en
serialiseert in camelCase; behoud alle veldwaarden, inclusief `null`. Dek de
volledige mapping af met een JSON-fixture. **Klaar als:** het zelfstandige Maven-project bouwt en de
fixturetest het inlezen en serialiseren van `Station` controleert.

## 3. Radio Browser en mpv als aparte componenten

Deze twee onderdelen kunnen na stap 2 onafhankelijk worden gebouwd.

| Component | Werk en controle |
|---|---|
| `StationRepository` | Scheid DNS-ontdekking en randomisering van de `RestClient`-aanroep zodat tests geen live DNS nodig hebben. Implementeer HTTPS, de vereiste zoekparameters en `User-Agent`, en begrensde failover. Test met een vaste servervolgorde en `MockRestServiceServer` de aanvraag, failover bij een lege array of onbruikbare `urlResolved`, en uitputting van de serverlijst. |
| `MpvPlayer` | Start één mpv-proces op aanvraag. Wacht begrensd op de Unix-socket; scheid JSON-IPC-antwoorden van asynchrone events. Implementeer laden, stoppen met procesbeëindiging als terugval, polling en titelopvraging. Lees procesuitvoer doorlopend voor diagnose, bewaak procesverlies en ruim het eigen proces en de eigen socket op bij afsluiten. Test commando's, time-outs, een onbevestigde `stop`, titelvarianten en procesverlies met een nep-IPC-server en bestuurbare procesfixture. |

**Klaar als:** beide componenten onafhankelijk te testen zijn zonder live
Radio Browser, Keycloak of audiohardware.

## 4. Afspeelflow

Implementeer `RadioService` met een eenvoudige in-memory status (`state` en
huidig station) en één lus: haal een station op, leg het vast en speel het af
via `MpvPlayer`. Elke fout of mislukte poging wordt gelogd en leidt tot het
volgende station; er is geen maximum aantal pogingen en geen aparte afhandeling
per soort fout. De lus start geen nieuwe poging meer na de totale tijdslimiet;
dan volgt één algemene fout en wordt de status `STOPPED`. Gelijktijdige
verzoeken en onverwacht procesverlies krijgen geen aparte afhandeling.
**Klaar als:** unittests met mocks succes bij de eerste poging, een fout of
time-out die tot het volgende station leidt, het bereiken van de totale limiet,
statusbepaling en herhaald stoppen afdekken.

## 5. REST-API, beveiliging en OpenAPI

Verbind de service met `RadioController` voor `play`, `stop` en `status`. Leg
de succesresponses `200` en `204` en de foutresponse `500` uit de
specs vast; gebruik Problem Detail zonder interne details. Configureer zoals
in de backend stateless JWT-validatie op issuer en audience `pi`. Houd Swagger
UI, de bijbehorende assets en OpenAPI publiek en documenteer het
bearerschema, de velden en de responses met springdoc.

**Klaar als:** MVC- en beveiligingstests het volledige JSON-contract (ook
`title: null`), de foutresponses, `401` zonder geldig token en de publieke docs
controleren. Controleer dat een geweigerd verzoek de speler niet aanroept.

## 6. Container, documentatie en acceptatie op de Pi

Maak `radio/Containerfile` en de service `pi-radio` in de root-`compose.yaml`
conform de specs, inclusief
mpv, niet-rootgebruiker, `/dev/snd`, groepsrechten en de lokale poort. Schrijf
`radio/README.md` voor installatie, configuratie, Keycloak en audio; verwijs
naar Swagger voor het API-contract en vermeld dat `radio.sh` alleen referentie
is. Voeg de handleiding toe aan de root-README.

Voer vanuit de repositoryroot `mvn -f radio/pom.xml verify` uit en start met
`podman-compose up -d --build pi-radio` op de Pi. Doorloop de
[acceptatiecriteria](SPECS-radio.md#acceptatiecriteria) met een geldig token.
Controleer in het bijzonder hoorbare audio, vervangen zonder overlappende
streams en stoppen. Controleer dat een bezette
geluidskaart als een gewone mislukte afspeelpoging telt en dat andere
audiosoftware blijft draaien. **Klaar als:** de acceptatiecriteria slagen en
radio naast Keycloak geen andere services uit deze repository nodig heeft.
