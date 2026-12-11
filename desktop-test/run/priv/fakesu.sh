#!/bin/sh
if [ "$2" = "id" ]; then
  echo "uid=0(root) gid=0(root) groups=0(root)"
  exit 0
fi
exec java -cp '/tmp/tmp.Etz4Hfs2YL' com.cjd.spaceextract.RootHelperMain
