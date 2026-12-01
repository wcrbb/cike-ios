# 此刻 App — NAS / 云服务器部署说明（极简三分钟版）

这套服务端只用一个零依赖的 `moment_server.py`，不管你用 **家用 NAS（群晖 / 绿联 / 极空间 / 飞牛 fnOS / 威联通）** 还是 **阿里云 / 腾讯云服务器** 都能跑。

## 方式 A：NAS 用 Docker 一键启动（推荐）
1. 在 NAS 文件管理器里新建一个文件夹（例如 `docker/cike-moment`），把本目录下的 `moment_server.py`、`Dockerfile`、`docker-compose.yml` 放进去。
2. 在 NAS 的「Docker / 容器管理器 → 项目（Compose）」里选中这个文件夹启动即可（端口 `47833`）。
3. 如果想加访问密码（比如要映射到公网时），修改 `MOMENT_TOKEN=你的密码`。

## 方式 B：直接用 Python 运行（云服务器或电脑）
```bash
python3 moment_server.py
```

## 手机端怎么填？
在你的平板、华为手机、iPhone 上打开 **此刻 → ☰ 菜单 → 设置 → 设备同步**：
- 在「NAS / 云服务器地址」填入：`你的NAS局域网IP:47833`（例如 `192.168.1.88:47833`，公网穿透填 `域名:端口` 或 `https://域名`）
- 如果设了 `MOMENT_TOKEN` 口令就填入口令，没设留空
- 点一下「测试连接」显示成功、开启开关即可！
