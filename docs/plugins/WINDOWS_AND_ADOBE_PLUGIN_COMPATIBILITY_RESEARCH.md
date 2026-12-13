# Windows and Adobe Plugin Compatibility Research

## Findings

After Effects effect plug-ins are not standalone image filters. Adobe's host calls a plug-in entry point with a command selector, input/output state, parameter definitions and an output image. A normal effect must implement the required global setup, parameter setup and render selectors; SmartFX adds pre-render/render selectors. General plug-ins (AEGPs), import/export plug-ins (AEIOs), panels and scripts use additional host services. Therefore, making a PE file load is only the first compatibility layer: Kinetic must also implement the host-side Adobe API and its callback/suite behavior.

Primary API references:
- Adobe's C++ SDK guide: https://ae-plugins.docsforadobe.dev/intro/what-can-i-do/
- Entry point and PF callback contract: https://ae-plugins.docsforadobe.dev/effect-basics/entry-point/
- Command selector lifecycle: https://ae-plugins.docsforadobe.dev/effect-basics/command-selectors/
- Adobe's UXP After Effects host API: https://developer.adobe.com/after-effects/uxp/after-effects-api/

## Windows .aex execution route

A Windows .aex is a PE DLL. Android's dynamic linker loads ELF shared libraries, not PE DLLs, so it cannot be passed to dlopen or System.load. The practical compatibility stack to investigate is:

1. PE/Win32 execution: Wine supplies Windows loader and Win32 API behavior.
2. CPU translation on ARM64: Hangover is specifically designed to run x86/x86-64 Windows applications on ARM64 Wine using an emulator boundary (the project documents an ARM64EC/FEX route). Box64 is useful for x86-64 Linux userspace/Wine combinations, but it is not itself a PE loader.
3. Adobe host emulation: implement the AE SDK entry point, selector lifecycle, PF parameter/world structures, suites, callbacks, memory handles, threading, GPU interfaces and AEGP/AEIO services as required by each plugin.
4. Kinetic renderer bridge: adapt Kinetic frame buffers, color formats, time, parameters and cancellation into the emulated PF world and copy/convert the output back.

Relevant upstream runtime references:
- Wine + Box64 architecture: https://github.com/deepin-community/box64/blob/master/docs/WINE.md
- Hangover x86/x64-on-ARM64 architecture: https://github.com/AndreRH/hangover
- Box64 scope and Wine notes: https://github.com/ptitseb/box64

This route is technically plausible for some Windows plug-ins, but it is not currently a drop-in Android runtime. Hangover's emulator integration and Android process/runtime integration need dedicated engineering and device testing. Compatibility will also vary with a plugin's Win32 calls, compiler runtime, GPU dependencies, licensing checks and Adobe SDK features. A Windows plugin that expects CUDA, DirectX or a desktop-only service may still need a compatible implementation or may not be portable.

## macOS .plugin

A macOS bundle contains Mach-O code and depends on macOS frameworks and ABI conventions. Wine is a Windows compatibility layer, not a macOS runtime. Android cannot load the bundle directly. A general-purpose macOS-to-Android binary compatibility stack would require a Mach-O loader, Darwin system/framework compatibility and host API translation; no production-ready Android stack was found in this research. The reliable path is source-level port/rebuild to Android, or a separately authored compatible implementation.

## CEP, UXP, scripts and presets

These are separate compatibility projects, not native effect binaries:
- CEP requires its extension host, CSInterface behavior, supported Node/Chromium services and AE scripting bridge.
- UXP requires UXP module APIs and the After Effects host API. Adobe publishes an After Effects-specific UXP API reference.
- ExtendScript requires a broad AE object model and matching semantics. A JavaScript interpreter alone is not full ExtendScript compatibility.
- JSXBIN is a compiled proprietary format; source JSX is the practical porting route where no compatible runtime is available.
- FFX requires a real preset parser/translator that preserves property values, keyframes, interpolation and metadata.

## Current Kinetic implementation boundary

Kinetic now has a versioned Android native-port ABI and a trusted-library loader/renderer bridge. This is the executable path for plug-ins rebuilt for Android. It is distinct from Windows PE execution and does not make AEX files runnable.

The next major work is the Windows PE runtime (Wine + ARM64 translation) and Adobe host API implementation, followed by routing those effect calls through Kinetic's render graph. This research does not establish universal compatibility or claim that every plugin has been tested.
