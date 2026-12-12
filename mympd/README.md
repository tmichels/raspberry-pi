# MPD en myMPD

MPD speelt muziek uit `/home/thomas/muziek` af via de HiFiBerry. myMPD biedt
de bediening op de telefoon. Beide draaien als systemd-service op dezelfde
Ubuntu Server als de HTTPS-proxy.

Het volume regel je op de Denon. De wachtrij en afspeelstatus blijven bewaard
bij een normale herstart; wijzigingen in de muziekmap worden automatisch
gescand. Voor onafhankelijk luisteren op de telefoon is
[Navidrome](../navidrome/README.md) beschikbaar.

## MPD installeren

Voer de commando's op de Pi uit vanuit de root van deze repository:

```sh
sudo apt update
sudo apt install mpd mpc alsa-utils acl
```

MPD gebruikt de meegeleverde [mpd.conf](mpd.conf). Bewaar eerst een eventueel
bestaand configuratiebestand en installeer daarna dit bestand:

```sh
sudo cp -n /etc/mpd.conf /etc/mpd.conf.backup
sudo install -m 0644 mympd/mpd.conf /etc/mpd.conf
sudo install -d -o mpd -g audio -m 0755 /var/lib/mpd/playlists
```

Geef MPD toegang tot de muziek en de geluidskaart:

```sh
sudo setfacl -m u:mpd:--x /home/thomas
sudo setfacl -R -m u:mpd:rX /home/thomas/muziek
sudo find /home/thomas/muziek -type d -exec setfacl -d -m u:mpd:rX {} +
sudo usermod -aG audio mpd
sudo -u mpd ls /home/thomas/muziek
```

De apparaatnaam in de configuratie is `plughw:sndrpihifiberry,0`. Controleer
met `aplay -l` of de HiFiBerry op deze Pi dezelfde kaartnaam heeft.

De configuratie laat MPD alleen luisteren op `127.0.0.1:6600`. Schakel
socketactivatie uit, zodat systemd niet onafhankelijk daarvan op een
netwerkpoort luistert:

```sh
sudo systemctl disable --now mpd.socket
sudo systemctl enable --now mpd.service
sudo systemctl restart mpd.service
mpc update
```

De eerste scan kan even duren. Controleer met `mpc listall | head` of er
nummers verschijnen. Controleer ook met `ss -ltn '( sport = :6600 )'` dat MPD
alleen op `127.0.0.1:6600` luistert.

## myMPD installeren

Gebruik de [officiële pakketbron](https://jcorporation.github.io/myMPD/010-installation/prebuild-packages-debian.html)
voor de Ubuntu-versie op de Pi:

```sh
sudo apt install curl gnupg
. /etc/os-release
curl -fsSL "https://download.opensuse.org/repositories/home:/jcorporation/xUbuntu_${VERSION_ID}/Release.key" \
  -o /tmp/mympd-release.key
gpg --show-keys --fingerprint /tmp/mympd-release.key
```

Controleer de vingerafdruk onafhankelijk tegen de officiële handleiding. Die is
`A37A ADC4 0A1C C6BE FB75 372F AA09 B8CC E895 BD7D`. Ga niet verder als deze
afwijkt of de pakketbron voor jouw Ubuntu-versie niet bestaat.

```sh
gpg --dearmor < /tmp/mympd-release.key |
  sudo tee /usr/share/keyrings/jcorporation.github.io.gpg > /dev/null
echo "deb [signed-by=/usr/share/keyrings/jcorporation.github.io.gpg] https://download.opensuse.org/repositories/home:/jcorporation/xUbuntu_${VERSION_ID}/ ./" |
  sudo tee /etc/apt/sources.list.d/jcorporation.list
sudo apt update
```

Controleer vóór installatie met `ss -ltn '( sport = :6681 )'` dat poort
6681 vrij is. Leg de luisterinstellingen vervolgens vóór de installatie vast:
een pakketinstallatie kan de service direct starten. myMPD gebruikt dan
uitsluitend HTTP op localhost; de proxy verzorgt HTTPS. De systemd-override
blijft ook na pakketupdates gelden.

```sh
sudo install -d -m 0755 /etc/systemd/system/mympd.service.d
sudo tee /etc/systemd/system/mympd.service.d/proxy.conf > /dev/null <<'EOF'
[Service]
Environment="MYMPD_SSL=false"
Environment="MYMPD_HTTP_HOST=127.0.0.1"
Environment="MYMPD_HTTP_PORT=6681"
Environment="MYMPD_MYMPD_URI=https://thomasmichels.nl/denon"
EOF
sudo apt install mympd
sudo systemctl daemon-reload
sudo systemctl enable --now mympd
sudo systemctl restart mympd
```

Controleer met `ss -ltn '( sport = :6681 or sport = :8443 )'` dat poort
6681 alleen op `127.0.0.1` luistert en dat myMPD niet op 8443 luistert.

## Proxy en bediening

De [proxyconfiguratie](../proxy/nginx.conf) stuurt `/denon/` door naar myMPD
op `127.0.0.1:6681` en staat alleen `192.168.178.0/24` en localhost toe.
Pas de toegestane adressen aan als je thuisnetwerk anders is. Een IP-filter is
geen gebruikersauthenticatie; iedereen in het toegestane netwerk kan de
speler bedienen. Open geen routerpoorten voor deze bediening.

Controleer en herlaad de proxy vanuit de repositoryroot:

```sh
podman-compose exec pi-proxy nginx -t &&
podman-compose exec pi-proxy nginx -s reload
```

Open op je telefoon `https://thomasmichels.nl/denon/` of gebruik de knop
**Denon**. Stel zo nodig onder **Main menu → MPD connection** de host in op
`127.0.0.1` en de poort op `6600`. Selecteer een nummer en begin met een laag
volume op de Denon.

## Controleren

```sh
sudo systemctl status mpd mympd --no-pager
sudo journalctl -u mpd -u mympd -n 50 --no-pager
mpc status
```

Als wijzigingen niet worden opgepikt, start dan handmatig een scan met
`mpc update` en controleer de MPD-logs.
