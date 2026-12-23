export function createDeletionBatcher(fetcher, schedule = callback => setTimeout(callback, 0)) {
  let pending = new Map(), scheduled = false
  async function flush() {
    const batch = pending; pending = new Map(); scheduled = false
    const entries = [...batch.entries()]
    for (let start = 0; start < entries.length; start += 200) {
      const chunk = entries.slice(start, start + 200)
      try {
        const result = await fetcher(chunk.map(([, value]) => value.record))
        for (const [key, value] of chunk) for (const listener of value.listeners) listener.resolve(result[key] || { allowed: false })
      } catch (error) { for (const [, value] of chunk) for (const listener of value.listeners) listener.reject(error) }
    }
  }
  return (kind, id) => new Promise((resolve, reject) => {
    const key = `${kind}:${id}`
    if (!pending.has(key)) pending.set(key, { record: { kind, id }, listeners: [] })
    pending.get(key).listeners.push({ resolve, reject })
    if (!scheduled) { scheduled = true; schedule(flush) }
  })
}
