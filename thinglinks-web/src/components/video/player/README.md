# Video player assets and loading

The unified player lives in this directory. Jessibuca remains the default route; `flv.js` and `hls.js` are direct runtime dependencies loaded through cached dynamic imports only when their player is selected.

## Vendored Jessibuca provenance

The three runtime files under `public/jessibuca/` are an exact copy of the upstream [Jessibuca v3.2.0](https://github.com/langhuihui/jessibuca/tree/v3.2.0) `dist/` output at commit `5bb7ea2fa8056562fdac6222932c780ee236117e`:

| File           | SHA-256                                                            |
| -------------- | ------------------------------------------------------------------ |
| `jessibuca.js` | `97e75e16fa020aa2312566af566adde85ec09b5d8383a1288346cc66e6968b0e` |
| `decoder.js`   | `e8a6c6e0ff51570e76f47b5cebbe355c5ddf8b4261bbe4d0d5f61a72106396a9` |
| `decoder.wasm` | `2f8638a5db551b5ab7df828522713f673e0104e2fe1be70b3d93857e487d7115` |

The version was verified by byte-for-byte SHA-256 comparison against that tag; the minified bundle itself does not expose reliable version metadata.

`public/resource/jessibuca-pro/` is a repository-local compatibility adapter around the open-source v3.2.0 build, not a vendored or licensed Jessibuca Pro distribution. Its header documents how to replace it if a licensed Pro build is introduced.

## WebRTC contract

WebRTC playback posts the raw local SDP body to the exact backend-provided endpoint with `Content-Type: application/json`. The response must be JSON with numeric `code: 0`, `type: "answer"`, and a non-empty `sdp`. Playback fails closed unless the browser offers only PCMA at 8000 Hz for audio. Production success still depends on the approved media-server image, HTTPS/RTC proxy topology, and real browser/device verification.
