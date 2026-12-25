# 🧩 SKPM  
**SkriptLabs Package Manager for Skript**

SKPM is a lightweight and extensible **package manager for Skript** on Minecraft servers.  
Its goal is simple: stop manually downloading ZIP files, moving folders, and restarting servers like it’s 2014.

---

## ✨ Features

- 📦 List and search available packages  
- 📥 Install, update and remove packages without a restart  
- 🧩 Automatic dependency installation, with Skript, plugin and server version checks  
- 🌐 Centralized repository support  
- ⚡ Lightweight and fast  
- 🧠 Modular and extensible design  
- 🛠️ Developer-friendly architecture  
- 🔌 Designed for future web and API integrations  

---

## 🚀 Installation

Requires a Spigot or Paper server 1.20+ with [Skript](https://github.com/SkriptLang/Skript/releases) installed.

1. Download the latest release from the **Releases** page  
2. Drop the JAR into your `plugins/` folder  
3. Start or restart your server  
4. Run:

```
/skpm
```

---

## 📖 Commands

| Command | Description |
|--------|-------------|
| `/skpm` | Show the help menu |
| `/skpm list` | List available packages |
| `/skpm search <text>` | Search packages by name, description or tag |
| `/skpm install <package>` | Install a package and the packages it depends on |
| `/skpm update` | Update all installed packages |
| `/skpm remove <package>` | Remove a package |
| `/skpm repo` | Show the active repository URL |

All commands need the `skpm.admin` permission, which operators have by default.

Scripts are installed to `plugins/Skript/scripts/skpm/`. If you edited an installed script, updating or removing it
saves your version next to it as `<package>.sk.bak`.

---

## 🌍 Repository

SKPM currently uses a centralized index hosted by SkriptLabs:

```
https://github.com/Skriptlabs-MC/skpm-skripts
```

To use another repository with the same file layout, change `repo-url` in `plugins/SKPM/config.yml` and restart.
`timeout` is the network timeout in milliseconds.

---

## 🛣️ Roadmap

Planned features and long-term goals:

### Core Package Management
- 📦 Offline package cache  
- ⚔️ Detection of packages that conflict with each other  

### SkriptLabs Web Integration
- 🌐 Full integration with the **SkriptLabs website**  
- 🔑 Account-based authentication for developers  
- 📊 Live **download counts and usage statistics**  
- 🏷️ Package pages with versions, changelogs, and metadata  
- ⭐ Ratings and reviews system  

### Moderation & Security
- 🤖 **AI-powered package moderation** (malicious code detection, quality checks, policy enforcement)  
- 🛡️ Automated scanning for unsafe or suspicious scripts  
- 📜 Package verification and signing system  

### Developer Tools
- 🧪 CLI tools for package publishing  
- 🚀 One-command upload to SkriptLabs repository  
- 📝 Automatic changelog generation  
- 🔄 CI/CD integration support  

### Server & Community Features
- 📡 Telemetry system (opt-in) for anonymous usage insights  
- 🔔 Update notifications in-game  
- 🧠 Smart recommendations based on installed packages  

---

## 🧪 Development

### Build

Requirements:
- Java 17+  
- Maven  

Build the project:

```
mvn clean package
```

The compiled JAR will be located in:

```
target/
```

---

## 🤝 Contributing

Pull requests are welcome.  
If you are planning major changes, open an issue first so the roadmap does not split into parallel universes.

---

## 📜 License

This project is licensed under the **GNU General Public License v3.0 (GPL-3.0)**.

You are free to:
- Use the software for any purpose  
- Study and modify the source code  
- Distribute copies  
- Distribute modified versions  

Under the condition that:
- Any distributed version (modified or not) must also be licensed under **GPL v3.0**  
- Source code must be made available when distributing binaries  

See the full license in the `LICENSE` file for details.