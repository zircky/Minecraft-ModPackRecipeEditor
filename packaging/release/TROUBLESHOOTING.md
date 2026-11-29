# Troubleshooting

| Status | What to check |
| --- | --- |
| `CLIENT_DISCONNECTED` | Open a world in the matching Minecraft instance. Select its session file and connect in Runtime. Previously saved data remains available. |
| `CLIENT_PREVIEW_CAPABILITY_MISSING` | Verify the installed Companion version, Forge profile, and that the connection is to the client instance. The dedicated server cannot render item images. |
| `CLIENT_ERROR` | Check Minecraft's `latest.log` and the Desktop log via **Open Logs Folder**. After restoring the connection, choose **Resume** in Preview Cache. |
| `RENDERING_UNSUPPORTED` | Some item models require the Minecraft client renderer. Connect the matching client and collect missing previews. Inspect the resource diagnostics for the specific failure. |

A Companion JAR change can change the modpack fingerprint. The previous snapshot and PNGs remain on disk under the original fingerprint. Open or capture a snapshot for the current modpack. Runtime capabilities depend on the game, loader, and active client session.
