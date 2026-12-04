# Gaurishankar module map

The browser keeps the existing Pantheon engine/protection implementation as a
reusable base and adds explicit blueprint boundaries:

`app`, `core-model`, `browser-kernel`, `engine-gecko`, `feature-hud`,
`feature-modes`, `feature-notes`, `feature-offline`, `feature-privacy`,
`feature-identity`, `feature-downloads`, `feature-permissions`, `feature-spaces`,
`feature-accessibility`, `feature-ai-readonly`, `data-local`, `security`,
`webext-core`, `test-site-suite`, and `build-logic`.

`core-model` contains serializable state and `browser-kernel` contains pure tab
reducers. `feature-hud`, `feature-modes`, `security`, `data-local`, and
`webext-core` contain dependency-light contracts. `app/src/prime` remains the
thin GeckoView adapter while the cache is incomplete. The remaining feature
directories are explicit integration boundaries so they cannot accidentally
import Gecko classes or credentials.
