# Encholocar

[![Android](https://github.com/DavidValenciaX/encholocar/actions/workflows/android.yml/badge.svg)](https://github.com/DavidValenciaX/encholocar/actions/workflows/android.yml)
[![Backend](https://github.com/DavidValenciaX/encholocar/actions/workflows/backend.yml/badge.svg)](https://github.com/DavidValenciaX/encholocar/actions/workflows/backend.yml)

Juego de encholocamiento basado en físicas e IA.

Monorepo con dos proyectos:

| Carpeta | Qué es | Cómo empezar |
| --- | --- | --- |
| [`android/`](android/) | App Android nativa (Kotlin + Jetpack Compose) | [android/README.md](android/README.md) |
| [`backend/`](backend/) | Cloudflare Worker: genera y comparte los fondos y texturas entre todos los jugadores, sin que las claves de las APIs viajen en la app | [backend/README.md](backend/README.md) |

Las reglas para modificar cualquiera de los dos, y los tests que exige cada cambio, están en
[AGENTS.md](AGENTS.md).

```powershell
.\android\dev.ps1 test    # tests de la app, desde la raíz
cd backend; npm test       # tests del backend
```
