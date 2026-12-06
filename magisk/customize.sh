# HyperIsland: ставит приложение-модуль и, если есть Vector, сам включает его для SystemUI
SKIPUNZIP=0
PKG=kg.umar.island

if [ "$API" -lt 30 ]; then abort "! Нужен Android 11 или новее"; fi

ui_print "- Ставлю приложение HyperIsland"
cp "$MODPATH/HyperIsland.apk" /data/local/tmp/HyperIsland.apk
chmod 644 /data/local/tmp/HyperIsland.apk
if pm install -r /data/local/tmp/HyperIsland.apk >/dev/null 2>&1; then
  ui_print "  готово"
else
  ui_print "! Не получилось поставить само. Файл оставил тут:"
  ui_print "  /data/local/tmp/HyperIsland.apk — поставь его вручную"
fi
[ -n "$(pm path $PKG 2>/dev/null)" ] && rm -f /data/local/tmp/HyperIsland.apk

CLI=/data/adb/lspd/cli
if [ -x "$CLI" ] && "$CLI" modules enable $PKG >/dev/null 2>&1 && "$CLI" scope set $PKG com.android.systemui/0 com.android.launcher3/0 >/dev/null 2>&1; then
  ui_print "- Модуль включён в Vector для «Системного интерфейса»"
else
  ui_print "- Открой LSPosed/Vector → Модули → HyperIsland,"
  ui_print "  включи и отметь «Системный интерфейс» (com.android.systemui)"
  ui_print "  и лаунчер (com.android.launcher3), если он есть в списке"
fi
ui_print "- Перезагрузи телефон. Настройки — в приложении HyperIsland."