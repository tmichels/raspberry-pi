# HTTPS-proxy op de Pi

Deze handleiding behandelt alleen TLS-certificaten en Nginx. De applicaties
en Keycloak worden afzonderlijk ingericht: volg daarvoor de
[frontend](../frontend/README.md), [backend](../backend/README.md) en
[Keycloak](../keycloak/README.md)- en [Navidrome](../navidrome/README.md)-handleidingen. Start die services voordat je
de proxy controleert.

| HTTPS-adres | Nginx-bestemming op de Pi |
|---|---|
| `https://thomasmichels.nl` | Frontend op `127.0.0.1:8081` |
| `https://login.thomasmichels.nl` | Keycloak op `127.0.0.1:9000` |
| `https://thomasmichels.nl/api/radio/` en `/radio/swagger-ui.html` | Radio-app op `127.0.0.1:8082` |
| `https://thomasmichels.nl/backend/swagger-ui.html` | Backend via frontend op `127.0.0.1:8081` |
| `https://thomasmichels.nl/stream/` | Navidrome op `127.0.0.1:4533` |
| `https://thomasmichels.nl/denon/` | myMPD op `127.0.0.1:6681` |
| `https://gitlab.thomasmichels.nl` | GitLab op `127.0.0.1:8929` |
| `https://registry.thomasmichels.nl` | GitLab Container Registry op `127.0.0.1:5050` |
| `gitlab.thomasmichels.nl:2222` (SSH) | GitLab-SSH op `127.0.0.1:2223` |

Nginx stuurt HTTP-verzoeken met status 308 door naar HTTPS op hetzelfde domein.
`/stream` wordt doorgestuurd naar `/stream/`. De paden `/radio/` (documentatie)
en `/api/radio/` (API) gaan rechtstreeks naar de radio-app. De frontend-proxy
stuurt `/backend/` (documentatie) en de overige `/api/`-paden naar de backend.
HTTP/2 is ingeschakeld op de HTTPS-servers.
De route `/denon/` is beperkt tot localhost en `192.168.178.0/24`; zie de
[MPD-handleiding](../mympd/README.md) voor de installatie.
GitLab en GitLab-SSH op poort 2222 zijn beperkt tot localhost en
`192.168.178.0/24`; zie de
[GitLab-handleiding](../gitlab/README.md) voor de inrichting.

## Namen en certificaat

Voer de proxycommando's op de Pi uit. Voer ze vanuit de root van deze
repository uit, tenzij anders vermeld. Gebruik alleen het lokale netwerk;
open geen routerpoorten.

Laat alle domeinnamen in je lokale netwerk naar de Pi verwijzen.
Installeer Certbot op de Pi en vraag één certificaat voor alle namen aan:

```sh
sudo apt update
sudo apt install certbot
sudo certbot certonly \
  --manual \
  --preferred-challenges dns \
  -d login.thomasmichels.nl \
  -d gitlab.thomasmichels.nl \
  -d registry.thomasmichels.nl \
  -d thomasmichels.nl
```

Voeg de door Certbot opgegeven TXT-records toe bij je DNS-provider. Voor deze
domeinen gebruiken we Cloudflare:

| Naam in Cloudflare       | Volledige recordnaam                       |
|--------------------------|--------------------------------------------|
| `_acme-challenge.login`  | `_acme-challenge.login.thomasmichels.nl`   |
| `_acme-challenge.gitlab` | `_acme-challenge.gitlab.thomasmichels.nl`  |
| `_acme-challenge.registry` | `_acme-challenge.registry.thomasmichels.nl` |
| `_acme-challenge`        | `_acme-challenge.thomasmichels.nl`         |

Bevestig een controle pas in Certbot nadat de waarde publiek zichtbaar is:

```sh
dig @1.1.1.1 TXT _acme-challenge.login.thomasmichels.nl +short
dig @1.1.1.1 TXT _acme-challenge.gitlab.thomasmichels.nl +short
dig @1.1.1.1 TXT _acme-challenge.registry.thomasmichels.nl +short
dig @1.1.1.1 TXT _acme-challenge.thomasmichels.nl +short
```

Controleer na succes met `sudo certbot certificates` waar Certbot het
certificaat heeft opgeslagen. De commando's hieronder gaan uit van
`/etc/letsencrypt/live/pi.thomasmichels.nl`. De domeinnamen van het
certificaat worden openbaar vastgelegd in Certificate Transparency-logs; de Pi
wordt daardoor niet publiek bereikbaar.

## Rootless inrichten

De proxy draait rootless via `compose.yaml`. Daarvoor zijn twee eenmalige
stappen met `sudo` nodig.

Een gewone gebruiker mag standaard geen poorten onder 1024 gebruiken. Sta
poort 80 en hoger toe:

```sh
echo 'net.ipv4.ip_unprivileged_port_start=80' |
  sudo tee /etc/sysctl.d/99-unprivileged-ports.conf
sudo sysctl --system
```

Hierdoor mag elke lokale gebruiker poorten vanaf 80 openen.

De bestanden in `/etc/letsencrypt` zijn alleen voor root leesbaar. Kopieer het
certificaat als gebruiker `thomas` naar `~/.local/share/pi-proxy/certs`; de
privésleutel blijft alleen voor die gebruiker leesbaar:

```sh
mkdir -p ~/.local/share/pi-proxy/certs
chmod 700 ~/.local/share/pi-proxy/certs
sudo install -o thomas -g thomas -m 0644 \
  /etc/letsencrypt/live/pi.thomasmichels.nl/fullchain.pem \
  ~/.local/share/pi-proxy/certs/
sudo install -o thomas -g thomas -m 0600 \
  /etc/letsencrypt/live/pi.thomasmichels.nl/privkey.pem \
  ~/.local/share/pi-proxy/certs/
```

Kopieer de bestanden, verplaats ze niet: Certbot heeft ze in
`/etc/letsencrypt` nodig. `install` kopieert de inhoud van de bestanden in
`live`, en zet direct de juiste eigenaar
en rechten. Gebruik `PROXY_CERT_DIRECTORY` in `compose.yaml` als je een andere
map wilt.

## Nginx controleren en starten

Start de proxy samen met de andere services via de
[root-README](../README.md#applicaties-starten-met-podman-compose). Compose
bouwt met `proxy/Containerfile` de image `localhost/pi-proxy`, met daarin
`nginx.conf` en de tijdzone Europe/Amsterdam. De certificaten zitten niet in de
image; die worden alleen-lezen gemount. De service
gebruikt `network_mode: host`, zodat Nginx de loopbackpoorten van de frontend
en Keycloak bereikt en het echte client-IP ziet. Navidrome draait in dezelfde
Compose-configuratie en is bereikbaar op `127.0.0.1:4533`. Voor de proxy is
geen poortpublicatie nodig.

Als je alleen de proxy wilt controleren of herstarten, gebruik Compose vanuit
de repositoryroot. Controleer eerst of poorten 80 en 443 vrij zijn:

```sh
ss -ltn '( sport = :80 or sport = :443 )'
```

Bouw de image en controleer de configuratie:

```sh
podman-compose build pi-proxy &&
podman-compose run --rm pi-proxy nginx -t
```

Ga alleen verder bij `syntax is ok` en `test is successful`. Start
de proxy met:

```sh
podman-compose up -d pi-proxy
```

Na een wijziging aan `nginx.conf` moet de image opnieuw worden gebouwd; een
reload is dan niet genoeg. Bouw, test en vervang de container met:

```sh
podman-compose build pi-proxy &&
podman-compose run --rm pi-proxy nginx -t &&
podman-compose up -d pi-proxy
```

Controleer vanaf de client of HTTP naar HTTPS wordt doorgestuurd en of alle
HTTPS-adressen bereikbaar zijn:

```sh
curl -I http://login.thomasmichels.nl
curl -I https://login.thomasmichels.nl
curl -I http://gitlab.thomasmichels.nl
curl -I https://gitlab.thomasmichels.nl
curl -I https://thomasmichels.nl/radio/swagger-ui.html
curl -I https://thomasmichels.nl/backend/swagger-ui.html
curl -I http://thomasmichels.nl/stream
curl -I https://thomasmichels.nl/stream
curl -I https://thomasmichels.nl/stream/
```

Voor HTTP verwacht je status 308 en een `Location` met de HTTPS-URL. Gebruik
geen `-k` (`--insecure`): daarmee slaat curl de certificaatcontrole over.
Bekijk proxylogs met `podman logs pi-proxy`.

Voor `http://thomasmichels.nl/stream` verwacht je een redirect naar
`https://thomasmichels.nl/stream`, niet naar het subdomein `pi`.
De HTTPS-route zonder afsluitende slash geeft vervolgens 308 naar `/stream/`.
Geeft die route 404, controleer dan met `podman-compose exec pi-proxy nginx -T`
of de container de HTTPS-server voor `thomasmichels.nl` en de
`location = /stream` bevat. Bouw en start de proxy anders opnieuw zoals hierboven.
Een eerder ontvangen 308 kan in de browser gecachet zijn; open dan direct
`https://thomasmichels.nl/stream/`.

## Onderhoud

De handmatige DNS-methode vernieuwt certificaten niet automatisch. Controleer
de geldigheid met `sudo certbot certificates` en vraag vóór het verlopen op
dezelfde manier een nieuw certificaat aan. Kopieer het daarna opnieuw met de
`install`-commando's uit [Rootless inrichten](#rootless-inrichten). Laat Nginx
na vernieuwing de certificaten opnieuw inlezen:

```sh
podman-compose exec pi-proxy nginx -t &&
podman-compose exec pi-proxy nginx -s reload
```

Nog te regelen: automatisch starten van de proxy na een Pi-herstart
(bijvoorbeeld met Quadlet) en automatische certificaatvernieuwing via
Cloudflare-DNS met daarna een Nginx-reload.
