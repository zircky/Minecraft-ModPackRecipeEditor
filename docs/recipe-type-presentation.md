# Recipe type presentation

Desktop reads [the bundled catalog](../desktop-ui/src/main/resources/dev/recipeeditor/ui/recipe-type-presentation.json)
and optionally `%APPDATA%\MinecraftRecipeEditor\recipe-type-presentation.user.json`
(`MRE_DATA_HOME/roaming` in isolated installations). Restart Desktop after editing.
The user file takes priority. A matching entry replaces the entire description for that key.
Within a file the serializer ID wins over the runtime recipe type ID.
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
* `icon` is an item ID. `layout` orders groups around one `->`. `capacity` accepts
  integers from 1 to 256 per group.
* `chanceScale` accepts `fraction`, `percent` or `gtDivide` (hundredths of a percent).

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
only numeric observations entirely in [0, 1] imply fractions. Other values are
shown raw with an unknown-scale warning. See the [snapshot distribution](reports/PHASE52B_CHANCE.md).
