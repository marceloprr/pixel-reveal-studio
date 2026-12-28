const zlib = require('node:zlib')
if (typeof zlib.createZstdDecompress !== 'function') {
  zlib.createZstdDecompress = () => {
    throw new Error('zstd decompression is not supported in this Node.js runtime')
  }
}

const workerThreads = require('node:worker_threads')
if (typeof workerThreads.markAsUncloneable !== 'function') {
  workerThreads.markAsUncloneable = () => {}
}

if (typeof Map.groupBy !== 'function') {
  Map.groupBy = function groupBy(items, callback) {
    const map = new Map()
    let i = 0
    for (const item of items) {
      const key = callback(item, i++)
      const list = map.get(key)
      if (list) list.push(item)
      else map.set(key, [item])
    }
    return map
  }
}

if (typeof Object.groupBy !== 'function') {
  Object.groupBy = function groupBy(items, callback) {
    const obj = Object.create(null)
    let i = 0
    for (const item of items) {
      const key = callback(item, i++)
      if (obj[key]) obj[key].push(item)
      else obj[key] = [item]
    }
    return obj
  }
}

if (typeof globalThis.Iterator === 'undefined') {
  globalThis.Iterator = class Iterator {
    [Symbol.iterator]() {
      return this
    }
    toArray() {
      const out = []
      for (const v of this) out.push(v)
      return out
    }
    find(fn) {
      let i = 0
      for (const v of this) if (fn(v, i++)) return v
      return undefined
    }
    some(fn) {
      let i = 0
      for (const v of this) if (fn(v, i++)) return true
      return false
    }
    every(fn) {
      let i = 0
      for (const v of this) if (!fn(v, i++)) return false
      return true
    }
    forEach(fn) {
      let i = 0
      for (const v of this) fn(v, i++)
    }
    *map(fn) {
      let i = 0
      for (const v of this) yield fn(v, i++)
    }
    *filter(fn) {
      let i = 0
      for (const v of this) if (fn(v, i++)) yield v
    }
  }
}

const vm = require('node:vm')
const origCreateContext = vm.createContext
vm.createContext = function patchedCreateContext(ctx, opts) {
  const out = origCreateContext.call(this, ctx, opts)
  if (out && typeof out.Iterator === 'undefined') {
    out.Iterator = globalThis.Iterator
  }
  return out
}
