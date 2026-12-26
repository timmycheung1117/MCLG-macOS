#!/bin/zsh
cd -- "${0:A:h}" || exit 1
jdk=$(/usr/libexec/java_home -F -v 25) || { echo "请安装 Java 25"; exit 1; }
exec "$jdk/bin/java" -Xdock:name=MCLG -jar MCLG.jar
