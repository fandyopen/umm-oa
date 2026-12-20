/** Normalize dictionary APIs locally without changing existing dictLabel/dictValue consumers. */
export function dictionaryOptions(rows) {
  if (!Array.isArray(rows)) return []
  return rows.map(row => ({ ...row, label: row.label ?? row.dictLabel, value: row.value ?? row.dictValue }))
    .filter(row => row.value !== undefined && row.value !== null && row.label !== undefined && row.label !== null)
}
