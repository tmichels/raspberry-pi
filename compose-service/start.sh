#!/bin/sh
set -e

cd /home/thomas/raspberry-pi
export GIT_TERMINAL_PROMPT=0
git pull
podman compose up -d --build