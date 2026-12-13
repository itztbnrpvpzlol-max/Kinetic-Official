# Kinetic Adobe Compatibility Port SDK v1

Kinetic accepts desktop Adobe plugin packages for inventory and inspection, but desktop executable files are not Android binaries. A port must be rebuilt for Android and must implement the Kinetic host contract.

## Supported compatibility paths

| Input | Kinetic path | Current behavior |
|---|---|---|
| `.kplug` | Sandboxed GLSL effect pack | Install and render through the existing KPlug runtime |
| `.jsx` | ExtendScript subset | Run through the isolated Rhino runtime; unsupported AE APIs need adaptation |
| `.zxp` / CEP | Panel bridge | Panel UI can be hosted; CEP services and AE host calls require shims |
| `.ccx` / UXP | Panel bridge | Panel UI can be hosted; UXP modules and AE host calls require shims |
| `.ffx` | Preset translator | Requires a format-aware property/keyframe translator |
| `.aex` | Android native port | Windows binary cannot run on Android; rebuild from source |
| macOS `.plugin` | Android native port | macOS binary cannot run on Android; rebuild from source |
| `.jsxbin` | Source replacement | Proprietary compiled script; obtain original JSX |

## Port manifest

Place `kinetic-port.json` beside the Android port library files:

```json
{
  "sdk": "kinetic-adobe-port",
  "sdkVersion": 1,
  "id": "vendor.effectpack",
  "name": "Example Effect Port",
  "version": "1.0.0",
  "adobeApi": "After Effects SDK",
  "sourceFormat": "native",
  "minHostVersion": 1,
  "abis": ["arm64-v8a", "armeabi-v7a", "x86_64"],
  "libraries": {
    "arm64-v8a": "libexample_port.so",
    "armeabi-v7a": "libexample_port.so",
    "x86_64": "libexample_port.so"
  },
  "effects": [{
    "matchName": "Vendor Example",
    "name": "Example Effect",
    "category": "Stylize",
    "parameters": [
      {"id": "amount", "label": "Amount", "type": "slider", "min": 0, "max": 100, "default": 25},
      {"id": "angle", "label": "Angle", "type": "angle", "min": 0, "max": 360, "default": 0},
      {"id": "enabled", "label": "Enabled", "type": "checkbox", "min": 0, "max": 1, "default": 1},
      {"id": "mode", "label": "Mode", "type": "popup", "min": 0, "max": 1, "default": 0, "options": ["Fast", "Quality"]},
      {"id": "center", "label": "Center", "type": "point", "min": 0, "max": 1, "default": 0.5, "defaults": [0.5, 0.5]}
    ],
    "parameterAliases": {"ADBE Amount": "amount"}
  }]
}
```

Parameter types supported by the manifest mapper: slider/float, angle, checkbox/bool, popup/choice, point, point3d, and color. Multi-component parameters are expanded into scalar components. Aliases map Adobe parameter identifiers to Kinetic parameter IDs.

## Native port requirements

- Rebuild source for Android NDK and the app's supported ABIs. Never rename a Windows `.aex` or macOS binary to `.so`.
- Keep Adobe SDK calls behind a compatibility layer; do not assume the Adobe host is present.
- Implement frame input/output, dimensions, pixel format, color space, time, quality, parameter values, cancellation, and error reporting in the port adapter.
- Avoid blocking the UI thread. Respect frame deadlines and cancellation.
- Do not bundle desktop runtimes or attempt to load arbitrary desktop executables.
- Native library loading is intentionally not enabled by the manifest parser alone. A future loader must enforce explicit trust, ABI matching, signature/hash verification, and process isolation where possible.

## Honest compatibility boundary

The manifest parser validates a port description and maps parameter schemas. It does not translate arbitrary machine code, implement the full Adobe SDK, or execute untrusted native libraries. Effects still require a real Android implementation. Use KPlug GLSL when the effect can be expressed as a bounded shader; use JNI/C++ when it needs native CPU/GPU processing.
