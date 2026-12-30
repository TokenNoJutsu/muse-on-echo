#!/bin/bash
# One silent frame per second of the Echo for N seconds. Usage: film.sh seconds outdir
set -eu; umask 077; mkdir -p "$2"
exec ffmpeg -hide_banner -loglevel error -y -f avfoundation -framerate 30 -video_size 1920x1080 -pixel_format nv12 \
  -i "HD Pro Webcam C920:none" -t "$1" -vf "crop=960:580:520:350,fps=1" "$2/f%04d.jpg"
