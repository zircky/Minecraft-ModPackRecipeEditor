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

At the first Phase 52B checkpoint only implicit fluids affect rendering. The other
fields are loaded and validated for the next checkpoint.
