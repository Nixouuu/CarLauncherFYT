P=com.fyt.carlauncher; T=$1
# Aucune commande ne peut geler toute la capture ; chaque étape est visible dans le journal.
adb() { timeout -k 5 60 adb "$@"; local r=$?; [ $r -lt 124 ] || echo "DELAI DEPASSE ($r) : adb $*" >&2; return $r; }
mkdir -p shots; adb shell wm size
adb shell wm density 160
adb shell settings put system font_scale 1.25
adb shell settings put global policy_control immersive.navigation=*
adb shell settings put secure location_providers_allowed +gps
ls -l app/build/outputs/apk/debug/app-debug.apk; date +%T
timeout -k 5 180 adb install -r app/build/outputs/apk/debug/app-debug.apk; r=$?; date +%T
if [ $r != 0 ]; then echo "INSTALLATION RATEE ($r)"; adb logcat -d | tail -60; exit 1; fi
for x in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION READ_CONTACTS CALL_PHONE; do adb shell pm grant $P android.permission.$x || true; done
adb shell cmd notification allow_listener $P/$P.CarNotificationListenerService || true
cap() { adb exec-out screencap -p > "shots/$1.png"; }
# Position avec vitesse et cap (phrase NMEA) : « geo fix » n'annonce pas de vitesse.
roule() { # lon lat noeuds cap
  local n; n=$(awk -v lon="$1" -v lat="$2" -v k="$3" -v c="$4" -v h="$(date -u +%H%M%S)" -v d="$(date -u +%d%m%y)" 'BEGIN{lon=-lon; a=int(lat); o=int(lon); printf "%s.00,A,%02d%07.4f,N,%03d%07.4f,W,%.1f,%.1f,%s", h, a,(lat-a)*60, o,(lon-o)*60, k, c, d}')
  adb emu geo nmea "\$GPRMC,$n,,,A*00" >/dev/null
}
shot() { # nom thème état attente
  echo "$(date +%T) $1"
  adb shell am force-stop $P
  adb logcat -c
  adb shell am start -W -n $P/.MainActivity --es theme "$2" --es state "$3" >/dev/null
  for i in $(seq $4); do adb emu geo fix -73.5673 45.5017 >/dev/null; sleep 1; done
  cap "$1"
  adb logcat -d -s AndroidRuntime:E | tail -30 > "shots/$1.log"
}
shot chauffe-$T normal music 15
if [ $T != autres ]; then
  shot $T-musique $T music 9
  shot $T-navigation $T nav 16
  for i in $(seq 12); do adb emu geo fix -73.5673 45.5017 >/dev/null; sleep 1; done; cap $T-navigation-suite
  adb logcat -d -s ZOOMTRACE > shots/$T-zoom-nav.log
  shot $T-titre-long $T long 8
  shot $T-pochette-claire $T light 8
  shot $T-rien-ne-joue $T idle 7
  adb shell am force-stop $P
  adb logcat -c
  adb shell am start -W -n $P/.MainActivity --es theme $T --es state music >/dev/null
  for i in $(seq 25); do adb emu geo fix $(awk "BEGIN{print -73.5673+$i*0.00012}") $(awk "BEGIN{print 45.5017+$i*0.00012}") 30 8 30 >/dev/null; sleep 1; done
  cap $T-roule
  adb logcat -c
  for i in $(seq 20); do roule $(awk "BEGIN{print -73.5643+$i*0.00018}") $(awk "BEGIN{print 45.5047+$i*0.00012}") 29 50; sleep 1; done
  cap $T-roule-vitesse
  adb logcat -d -s ZOOMTRACE > shots/$T-zoom-roule.log
  adb shell dumpsys meminfo $P | grep -E "TOTAL|Native Heap|Graphics|GL mtrack" > shots/$T-memoire.log
  adb logcat -d | grep -iE "maplibre|mbgl|AndroidRuntime" | sed 's/api_key=[^ &"]*/api_key=X/g' | tail -40 > shots/$T-carte.log
else
  shot reglages-haut normal settings 8
  adb shell input swipe 500 450 500 120 250; sleep 1; cap reglages-milieu
  adb shell input swipe 500 450 500 60 200; adb shell input swipe 500 450 500 60 200; sleep 1; cap reglages-bas
  shot recherche normal search 8
  shot recherche-tapee normal type 11
  shot telephone normal phone 6
  adb shell input tap 700 131; sleep 2; cap telephone-clavier
  adb shell pm clear $P >/dev/null; for x in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION READ_CONTACTS CALL_PHONE; do adb shell pm grant $P android.permission.$x || true; done
  adb shell am start -W -n $P/.MainActivity --es state music >/dev/null
  for i in $(seq 25); do adb emu geo fix $(awk "BEGIN{print -73.5673+$i*0.00012}") 45.5017 30 8 30 >/dev/null; sleep 1; done
  cap choix-en-roulant
  for i in $(seq 16); do adb emu geo fix -73.5643 45.5017 30 8 0 >/dev/null; sleep 1; done
  cap choix-1-style; adb logcat -c; adb shell input tap 840 330; sleep 2
  cap choix-2-carte; adb shell input tap 300 330; sleep 2
  cap choix-3-vehicule; adb shell input tap 150 330; sleep 9
  cap apres-choix
  adb logcat -d -s AndroidRuntime:E | tail -30 > shots/apres-choix.log
  adb shell am force-stop $P
  adb shell am start -W -n $P/.MainActivity --es theme normal --es state music --es oldmap 1 --es v auto >/dev/null
  for i in $(seq 20); do adb emu geo fix $(awk "BEGIN{print -73.5673+$i*0.00012}") 45.5017 30 8 30 >/dev/null; sleep 1; done
  cap ancienne-carte
  for v in old new; do
    adb shell am force-stop $P
    x=""; [ $v = old ] && x="--es oldmap 1 --es v arrow"
    adb shell am start -W -n $P/.MainActivity --es theme normal --es state nav $x >/dev/null
    for i in $(seq 32); do adb emu geo fix -73.5673 45.5017 >/dev/null; sleep 1; done
    cap carte-$v
  done
fi
find shots -name '*.log' -size -2c -delete
ls -l shots
