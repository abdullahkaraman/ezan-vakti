use tauri::{
    Runtime,
    plugin::{Builder, TauriPlugin},
};

#[cfg(target_os = "ios")]
tauri::ios_plugin_binding!(init_plugin_compass);

pub fn init<R: Runtime>() -> TauriPlugin<R> {
    Builder::new("compass")
        .setup(|_, api| {
            #[cfg(target_os = "android")]
            api.register_android_plugin("com.plugin.compass", "CompassPlugin")?;
            #[cfg(target_os = "ios")]
            api.register_ios_plugin(init_plugin_compass)?;
            Ok(())
        })
        .build()
}
