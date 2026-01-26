# 🧩 SKPM  
**SkriptLabs Package Manager for Skript**

SKPM is a lightweight and extensible **package manager for Skript** on Minecraft servers.  
Its goal is simple: stop manually downloading ZIP files, moving folders, and restarting servers like it’s 2014.

---

## ✨ Features

- 📦 List available packages  
- 🌐 Centralized repository support  
- ⚡ Lightweight and fast  
- 🧠 Modular and extensible design  
- 🛠️ Developer-friendly architecture  
- 🔌 Designed for future web and API integrations  

---

## 🚀 Installation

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
| `/skpm repo` | Show the active repository URL |

---

## 🌍 Repository

SKPM currently uses a centralized index hosted by SkriptLabs:

```
https://github.com/Skriptlabs-MC/skpm-skripts
```

This design enables advanced features such as:
- Package search  
- Automatic installation  
- Version management  
- Dependency handling  
- Analytics and usage tracking  

---

## 🛣️ Roadmap

Planned features and long-term goals:

### Core Package Management
- 🔍 `/skpm search <name>` — Search for packages in the repository  
- 📥 `/skpm install <package>` — Install packages directly from the index  
- 🔄 `/skpm update` — Update installed packages  
- 🗑️ `/skpm remove <package>` — Uninstall packages cleanly  
- 📦 Local package cache system  
- 🧩 Dependency resolution and conflict detection  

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
- 🌍 Custom repository support (self-hosted indexes)  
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
mvn3 clean package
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