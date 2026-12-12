#! /usr/bin/bash

# Kies random radiostation (zie api specs voor details de1.api.radio-browser.info/#List_of_all_radio_stations)
random_offset=$((RANDOM % 100000))
random_station=`curl -s "https://de1.api.radio-browser.info/json/stations/search?offset=$random_offset&limit=1&hidebroken=true" | jq  '.[0]'`
echo $random_station | jq -r '"\(.name) | \(.country) \(.languagecodes) | \(.homepage)"'
url=`echo $random_station | jq -r '.url'`

# Gebruik mocp om het gekozen radiostation af te spelen. Zodra status "PLAY" is, toon title informatie over het programma.
if ! pgrep -x "mocp" > /dev/null; then
    # Controleer of de mocp server al draait. Zo nee, start hem op.
    mocp -S
fi
mocp -l $url
sleep 1s
while [[ "$(mocp -Q %state)" != "PLAY" ]]; do
    sleep 1s
done
mocp -Q %title
