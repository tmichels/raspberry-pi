# Navidrome

Navidrome biedt de muziekcollectie op de Raspberry Pi aan via een webspeler.
Het draait samen met de overige services via de Compose-configuratie in de
root van dit project.

## Configuratie

Navidrome gebruikt `ND_BASEURL=/stream` en is via de
[HTTPS-proxy](../proxy/README.md) bereikbaar op
`https://thomasmichels.nl/stream/`. De proxy behoudt het pad `/stream/` bij het
doorsturen naar Navidrome. Het TLS-certificaat moet `thomasmichels.nl` dekken.

De muziekmap is alleen-lezen gekoppeld. De database, instellingen en cache
worden opgeslagen in een persistent Podman-volume. De deelfunctie staat uit;
luisteren vereist een Navidrome-account.

## Starten

Voer op de Pi vanuit de repositoryroot uit:

```sh
podman-compose up -d navidrome
```

Gebruik dit commando ook na een wijziging aan de Compose-instellingen:
Compose maakt de container waar nodig opnieuw aan. Alleen een herstart
neemt gewijzigde omgevingsvariabelen niet over.

Controleer op de Pi of Navidrome bereikbaar is:

```sh
curl -I http://127.0.0.1:4533/stream/
```

Herlaad vervolgens de proxy volgens de
[proxyhandleiding](../proxy/README.md#nginx-controleren-en-starten).
