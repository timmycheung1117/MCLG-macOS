# MCLG macOS

Java 版启动器。使用 JDK 25、Bash 和 Python 3，在仓库根目录执行以下命令。

```sh
bash scripts/build.sh
bash scripts/test.sh
java -jar build/MCLG.jar
```

测试只使用临时数据。构建并测试后可用 `java -cp build/MCLG.jar:build/tests VerifyTransfers` 和 `java -cp build/MCLG.jar:build/tests VerifySpeed` 在本机回环接口验证分段下载、回退和启动准备性能。传入已签名的版本目录可增加升级回归测试，例如 `bash scripts/test.sh ../releases/macOS/2.7.5`。测试使用独立的模拟旧版，验证签名、下载、替换、备份和异常处理。

主程序在 src/main/java，游戏进程桥接、外观和 Agent 分别放在 src/bridge、src/appearance 和 src/agent。vendor 保存 Gson、ASM、许可证和兼容模组的预编译类。设置 MIXIN_CLASSPATH 指向 Sponge Mixin 依赖可重新编译模组。构建只写 build，不修改已发布的 JAR。

参阅[使用说明](docs/使用说明.md)、[版本历史](CHANGELOG.md)和[发布约定](AGENTS.md)。

正式更新时自动同步原官网和花生壳国内镜像站。确认两站下载校验均通过、两个仓库都已审查和提交后，运行 `bash scripts/push-release.sh 版本号` 自动推送 GitHub。此脚本只推送两个源码仓库，不打包工作区。推送失败时可重新运行，不必重新构建或签名。
