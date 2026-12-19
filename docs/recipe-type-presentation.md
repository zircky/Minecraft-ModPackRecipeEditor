# Recipe type presentation

Desktop reads [the bundled catalog](../desktop-ui/src/main/resources/dev/recipeeditor/ui/recipe-type-presentation.json)
and optionally `%APPDATA%\MinecraftRecipeEditor\recipe-type-presentation.user.json`
(`MRE_DATA_HOME/roaming` in isolated installations). Use **Recipes → … → Перечитать описания**
after editing. An invalid user file produces a warning with the path and reason.
The user file takes priority. A matching entry replaces the entire description for that key.
Within a file the exact serializer ID wins over the exact runtime recipe type ID.
Otherwise the longest prefix with a trailing `*` wins. For example,
`"gtceu:*": {"chanceScale":"gtDivide"}` covers the GT namespace.
Unknown properties generate log warnings. A malformed file is ignored as a whole.

```json
{
  "example:oven": {
    "icon": "example:oven",
    "layout": ["/inputs", "->", "/result", "/steam"],
    "capacity": {"/inputs": 3},
    "implicitFluids": {
      "/steam": {"id": "example:steam", "role": "output"}
    },
    "chanceScale": "fraction"
  }
}
```

All entry properties are optional. Use JSON pointers such as `/steam` or `/outputs/0/amount`.
Escape a literal slash as `~1` and a tilde as `~0`.

* `implicitFluids` maps a positive integer amount in mB to a fixed fluid ID. Roles are
  `input` or `output`. The picker changes only the number. Without a declaration,
  a positive integer at the top level qualifies if exactly one registered fluid has
  that path. The inferred slot appears on the output side with an unconfirmed role.
  Use an explicit mapping when two namespaces share a path or the fluid is an input.
* `tierIcons` maps an Astral Sorcery altar's `required_type` to an item ID.
  For example, `{"resonance":"astralsorcery:altar_resonance"}` selects the resonance altar.
  The editor uses `icon` when the tier has no mapping.
* `icon` is an item ID. `layout` orders groups around one `->`. `capacity` accepts
  integers from 1 to 256 per group.
* `chanceScale` accepts `fraction`, `percent`, `gtDivide` (hundredths of a percent)
  or `weight`. Create sequenced assembly uses relative weights. Missing weights
  count as one. Other layouts without a known weight pool retain raw values.

For example, the Vat layout places `left_reagent`, `input` (fluid) and
`right_reagent` before the arrow, followed by `output`. Groups without layout
instructions retain their default order. Machine icons fall back to an item with
the recipe type ID. The result label uses the first output, then the first input,
then the recipe ID.

For each group the default capacity is the largest observed size for the same
serializer. A `+` needs a compatible example in the current index. Choosing a
resource appends one entry or creates the optional field. Blank positions are
visual only. Right-click to clear a slot when a smaller shape has been observed.
For Bottling Machine the second input converts `input` to `inputs`. Removing it
restores the singular form. Connected changes go through serializer validation.
Offline edits remain unverified.

The picker accepts 0 through 100 percent. For example, 20% writes `0.2` for
`fraction`, `20` for `percent` and `2000` for `gtDivide`. Without a setting,
only numeric observations entirely in [0, 1] with a positive sample imply fractions.
Zero-only observations show no data. Other values are
shown raw with an unknown-scale warning. See the [snapshot distribution](reports/PHASE52B_CHANCE.md).
