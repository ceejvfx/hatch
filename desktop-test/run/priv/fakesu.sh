#!/bin/sh
if [ "$2" = "id" ]; then
  echo "uid=0(root) gid=0(root) groups=0(root)"
  exit 0
fi
exec java -cp '/tmp/tmp.xs2nwFVFMW' com.cjd.spaceextract.RootHelperMain
