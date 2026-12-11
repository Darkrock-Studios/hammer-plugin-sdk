# hammer-plugin-kit

The Rust kit for writing plugins for [Hammer](https://hammer.ink), the novel writing app. A plugin is a
WebAssembly module that Hammer runs in a sandbox; this crate gives it Hammer's imports, a typed function
for each of Hammer's operations (`hammer::ops`), and the types for exports, actions, and text checks.

```toml
[lib]
crate-type = ["cdylib"]

[dependencies]
hammer-plugin-kit = "1.1"
```

```rust
use hammer::ops;

let scene = ops::scene::read(&project, id)?;
for image_id in hammer::images::find_ids(&scene.markdown) {
    let image = ops::image::get(&project, image_id)?;
    hammer::log::info(&format!("{}.{}: {} bytes", image.name, image.extension, image.content.len()));
}
```

`hammer::images` reads the `hammer://image/<id>` references Hammer writes for a project's images, and
`hammer::export::Archive` writes the reply of an exporter whose files Hammer zips.

`hammer::action` has an action's request and replies, the pages of fields and buttons among them;
`Field::file` asks the user for a file, which arrives as a `PickedFile` whose `read` gets its bytes
(Hammer 4.1 and later).

Operations whose descriptor names `bytes` send them raw instead of as base64: `ops::image::bytes`
reads an image's, and `ops::image::add::bytes` and `ops::image::replace::bytes` take them (Hammer 4.1
and later). `hammer::call_bytes` and `hammer::call_with_bytes` run any such operation by name.

`hammer::server` sends a request to a service on the user's own sync server, such as `languagetool`, as
the signed-in user, for a plugin whose manifest names it under `permissions.hammerServer`.
`hammer::server::languagetool` has typed `check` and `languages` for that service.

Build for `wasm32-unknown-unknown`. The [Rust template](https://github.com/Darkrock-Studios/hammer-plugin-rust)
is a working plugin to start from, and the
[SDK](https://github.com/Darkrock-Studios/hammer-plugin-sdk) has the recipes and the Kotlin and C kits.
