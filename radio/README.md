# Raspberry Pi-radio

De radio-applicatie zoekt een station via Radio Browser en speelt de stream
af met mpv op de Pi. De API vereist een Keycloak bearer-token. Voor endpoints,
velden en responses, zie de [Swagger UI](http://localhost:8082/radio/api/swagger-ui.html).
De documentatie is publiek; voor API-aanroepen is een geldig token vereist.
Via de HTTPS-proxy is de applicatie beschikbaar onder
`https://thomasmichels.nl/radio/`.

## Installeren en starten

Voer vanuit de repositoryroot uit op de Pi:

```sh
podman-compose up -d --build pi-radio
```

De service `pi-radio` staat in de root-`compose.yaml`, bouwt image
`localhost/pi-radio` en bindt aan `127.0.0.1:8082`. De container gebruikt
het gedeelde `pi-app`-netwerk. Voor Keycloak gebruikt de container
`host-gateway`; hij is niet afhankelijk van andere Compose-services. Zonder
servicenaam start `podman-compose up -d --build` alle services, zoals
beschreven in de
[root-README](../README.md#applicaties-starten-met-podman-compose). Bekijk logs
met:

```sh
podman logs -f pi-radio
```

De applicatie logt binnenkomende requests met methode en pad en na afloop
de HTTP-status en looptijd, ook voor geweigerde requests. Headers, queryparameters
en requestbodies worden niet gelogd. Afspeelpogingen tonen het station en de
stream-URL; mpv-uitvoer en mislukte IPC-responses zijn zichtbaar op het standaard
logniveau. Exceptions worden met stacktrace gelogd. Een afspeelverzoek kan
meerdere stations proberen binnen de standaard ingestelde limiet van 45 seconden.

Bijwerken kan met hetzelfde `up`-commando. Stop alleen de radio met:

```sh
podman-compose stop pi-radio
```

`radio.sh` blijft als referentie in de repository staan; de applicatie roept
dit script niet aan.

## Keycloak en configuratie

De JWT-issuer is standaard
`https://login.thomasmichels.nl/realms/donna` en de vereiste audience is
`pi`. De Pi moet `login.thomasmichels.nl` naar de host kunnen routeren;
Compose voegt hiervoor `host-gateway` toe. Configureer in Keycloak de audience
`pi` voor het gebruikte clienttoken. Raadpleeg de
[Keycloak-handleiding](../keycloak/README.md) voor de realm- en
clientconfiguratie.

Spring Boot-configuratie kan met omgevingsvariabelen worden aangepast.
Voor JWT-validatie zijn de standaardwaarden:

| Omgevingsvariabele | Standaard |
|---|---|
| `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI` | `https://login.thomasmichels.nl/realms/donna` |
| `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_AUDIENCES` | `pi` |

De `radio.*`-instellingen kunnen eveneens met hun Spring Boot-
omgevingsvariabelen worden overschreven:

| Omgevingsvariabele | Standaard |
|---|---|
| `RADIO_PLAY_TIMEOUT` | `45s` |
| `RADIO_BROWSER_DISCOVERY_HOST` | `all.api.radio-browser.info` |
| `RADIO_BROWSER_USER_AGENT` | `pi-radio/0.0.1` |
| `RADIO_BROWSER_DISCOVERY_TIMEOUT` | `5s` |
| `RADIO_BROWSER_REQUEST_TIMEOUT` | `5s` |
| `RADIO_MPV_EXECUTABLE` | `mpv` |
| `RADIO_MPV_SOCKET_PATH` | `/tmp/mpv-radio.sock` |
| `RADIO_MPV_AUDIO_DEVICE` | leeg (mpv kiest standaardapparaat) |
| `RADIO_MPV_PROCESS_START_TIMEOUT` | `5s` |
| `RADIO_MPV_START_TIMEOUT` | `5s` |
| `RADIO_MPV_IPC_TIMEOUT` | `2s` |

## Geconfigureerde radiostations

`GET /api/radio/stations` geeft een JSON-lijst met per station precies `name`
en `url`. Met het contextpad is de URL `/radio/api/radio/stations`.
Ook dit endpoint vereist een geldig bearer-token. Voorbeeldresponse:

```json
[
  {"name": "NPO Radio 1", "url": "https://icecast.omroep.nl/radio1-bb-mp3"},
  {"name": "NPO Radio 2", "url": "https://icecast.omroep.nl/radio2-bb-mp3"}
]
```

De lijst staat in `src/main/resources/radio-stations.yaml`, expliciet
geïmporteerd via `spring.config.import` in `application.properties`.
Het YAML-formaat is:

```yaml
radio:
  stations:
    - name: NPO Radio 1
      url: https://icecast.omroep.nl/radio1-bb-mp3
    - name: NPO Radio 2
      url: https://icecast.omroep.nl/radio2-bb-mp3
```

## Een stream-URL afspelen

`POST /radio/api/radio/play-url` speelt de aangeleverde stream direct af,
zonder Radio Browser. Het endpoint vereist een geldig bearer-token en een
JSON-body (`Content-Type: application/json`):

```sh
curl -X POST http://localhost:8082/radio/api/radio/play-url \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"url":"https://icecast.omroep.nl/radio1-bb-mp3"}'
```

Alleen absolute `http`- en `https`-URL's met een host zijn toegestaan; anders
volgt een `400`. De URL wordt eenmaal geprobeerd, met `RADIO_MPV_START_TIMEOUT`
als wachttijd voor het starten; mislukt dit, dan volgt een `500`. Bij een
directe stream is `station` in de response en in de status `null`.

## Audio

De container koppelt `/dev/snd` en gebruikt `group_add: ["keep-groups"]`.
Compose stelt `RADIO_MPV_AUDIO_DEVICE` in op
`alsa/plughw:CARD=sndrpihifiberry,DEV=0`, zodat mpv rechtstreeks via ALSA
naar de HiFiBerry speelt in plaats van naar de standaarduitgang (mogelijk HDMI).
Controleer met `aplay -l` of de kaartnaam klopt voor jouw Pi.
Start de container met rootless Podman als gebruiker die toegang heeft tot
de `audio`-groep; controleer op de Pi met `id` en `ls -l /dev/snd`. De
audiohardware en hoorbare weergave zijn alleen op de Pi te controleren.
Bevestig daar ook dat afspelen stopt of een lopend station vervangt zonder
overlappende streams. De applicatie beëindigt uitsluitend het mpv-proces dat
zij zelf heeft gestart.
