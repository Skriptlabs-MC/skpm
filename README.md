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
- ⚔️ Refuses packages that conflict with an installed one  
- 🔐 Verifies downloads against the hashes, and optionally the signature, of the repository index  
- 📦 Keeps a cache, so packages downloaded before still install while the repository is offline  
- 🔔 Tells admins about package updates  
- 🧠 Recommends packages based on what is installed  
- 🌐 Shows ratings and download counts from the website  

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
| `/skpm info <package>` | Show details, scan result and statistics |
| `/skpm recommend` | Suggest packages that fit the installed ones |
| `/skpm install <package>` | Install a package and the packages it depends on |
| `/skpm update` | Update all installed packages |
| `/skpm remove <package>` | Remove a package |
| `/skpm repo` | Show the active repository URL |

All commands need the `skpm.admin` permission, which operators have by default.

Scripts are installed to `plugins/Skript/scripts/skpm/`. If you edited an installed script, updating or removing it
saves your version next to it as `<package>.sk.bak`, then `.bak2` and so on.

---

## 🌍 Repository

Packages come from [skpm-skripts](https://github.com/Skriptlabs-MC/skpm-skripts), served through
[sk.efenow.xyz](https://sk.efenow.xyz), where you can also browse, rate and review them. To publish your own package,
see that repository's contributing guide.

---

## ⚙️ Configuration

`plugins/SKPM/config.yml`, read at server start:

| Key | Default | Meaning |
|-----|---------|---------|
| `repo-url` | `https://sk.efenow.xyz/repo` | Package source. Any host with the same file layout works, for example `https://raw.githubusercontent.com/Skriptlabs-MC/skpm-skripts/main` |
| `site-url` | `https://sk.efenow.xyz` | Website for statistics and package pages. Empty turns that off |
| `timeout` | `5000` | Network timeout in milliseconds |
| `public-key` | empty | When set, only an index signed with the matching private key is accepted |
| `update-check` | `true` | Look for updates at startup and every 6 hours |
| `telemetry` | `false` | Send anonymous usage data once a day |

With telemetry on, SKPM sends a random server ID, the installed packages with their versions, and the SKPM, Skript and
server versions. Nothing else is sent. Delete `plugins/SKPM/telemetry-id` to get a new ID.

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

To publish a release, push a tag that matches the version in `pom.xml`, such as `v1.0.0`. GitHub Actions builds the JAR
and attaches it to the release.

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