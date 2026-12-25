# pocket-l10n

`.arb` (app/lib/l10n/app_{zh,en,ja,ko,ru,es}.arb, zh = template) -> Kotlin accessors in
`io.github.kouzakiumi.dsh_pocket.core.platform.l10n`.

```
python3 -I tooling/pocket-l10n/pocket_l10n.py check    --arb-dir app/lib/l10n
python3 -I tooling/pocket-l10n/pocket_l10n.py generate --arb-dir app/lib/l10n --out native/core-platform/build/generated/l10n/kotlin/io/github/kouzakiumi/dsh_pocket/core/platform/l10n
python3 -I tooling/pocket-l10n/pocket_l10n.py check    --arb-dir app/lib/l10n --out <same dir>   # also verifies output is current
python3 -m unittest discover -s tooling/pocket-l10n/tests
```

Usage: `L10n.of(L10nLocale.En).chatTitle`, `L10n.forTag("ja-JP").agentsReady(3L)`.
Plain keys are extension properties, keys with placeholders are extension functions.
Types: `int`->`Long`, `num`->`Double`, `String`->`String`, `Object`->`Any`; `decimalPattern` formats by locale.
Output is split in 128-key shards (one internal object per locale and shard plus one accessor file per shard),
has no timestamps and is byte-reproducible. `check` fails on missing/extra keys, wrong `@@locale`,
undeclared placeholders, unsupported ICU and reserved names.
