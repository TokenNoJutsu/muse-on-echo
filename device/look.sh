#!/bin/bash
# One silent still from the Logitech C920, cropped to the Echo. Usage: look.sh out.jpg
set -eu
umask 077
timeout 25 ffmpeg -hide_banner -loglevel error -y -f avfoundation -framerate 30 -video_size 1920x1080 \
  -pixel_format nv12 -i "HD Pro Webcam C920:none" -ss 1.5 -frames:v 1 -vf "crop=960:580:520:350" -update 1 "$1"
