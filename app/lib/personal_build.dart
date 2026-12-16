/// Pocket release policies, including work-first defaults. Optional surfaces
/// are individually controlled by SlimModeState, not by changing this flag.
const workOnly = bool.fromEnvironment('DSH_ROOT_RELEASE');
