# 发布约定

开发构建不发布。每次正式更新同步公网官网，除非用户要求仅本地或不发布。更新 src/main/java 下的 Updates.VERSION 与 Engine.java、resources/changes.txt、CHANGELOG.md 和 docs/使用说明.md。界面变动时使用隔离数据更新 docs/screenshots 以及相邻 MCLG-Website 中的页面和三张截图。

执行 bash scripts/build.sh 和 bash scripts/test.sh。正式签名用 bash scripts/release.sh 版本号。保留原有更新公钥和工作区签名密钥，密钥绝不显示、复制、提交或打包。签名后仅在工作区存在 .private/pending-site 时按照工作区 AGENTS.md 同步官网。失败保留待发布记录。禁止降级、覆盖同号不同摘要或把开发构建作为原版本重新发布。
