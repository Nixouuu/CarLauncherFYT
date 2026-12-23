P=com.fyt.carlauncher; T=$1
mkdir -p shots
adb shell wm size 1024x600; adb shell wm density 160
adb shell settings put system font_scale 1.25
adb shell settings put global policy_control immersive.navigation=*
adb shell settings put secure location_providers_allowed +gps
adb install -r app/build/outputs/apk/debug/app-debug.apk
for x in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION READ_CONTACTS CALL_PHONE; do adb shell pm grant $P android.permission.$x || true; done
adb shell cmd notification allow_listener $P/$P.CarNotificationListenerService || true
cap() { adb exec-out screencap -p > "shots/$1.png"; }
shot() { # nom thème état attente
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
  shot $T-titre-long $T long 8
  shot $T-pochette-claire $T light 8
  shot $T-rien-ne-joue $T idle 7
else
  shot reglages-haut normal settings 8
  adb shell input swipe 500 450 500 120 250; sleep 1; cap reglages-milieu
  adb shell input swipe 500 450 500 60 200; adb shell input swipe 500 450 500 60 200; sleep 1; cap reglages-bas
  shot recherche normal search 8
  shot choix-du-style aucun music 8
  # toucher « Comme avant » : doit changer de disposition sans planter
  adb logcat -c; adb shell input tap 840 330; sleep 6
  cap apres-choix-comme-avant
  adb logcat -d -s AndroidRuntime:E | tail -30 > shots/apres-choix.log
fi
find shots -name '*.log' -size -2c -delete
ls -l shots
