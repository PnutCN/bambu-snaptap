// SPDX-License-Identifier: GPL-3.0-or-later
// Minimal ArkData surface for exercising the real repository SQL and error paths.
export const relationalStore = {
  SecurityLevel: { S1: 1 },
  async getRdbStore(context) {
    const { DatabaseSync } = await import('node:sqlite')
    const db = context.db ??= new DatabaseSync(':memory:')
    return {
      beginTransaction() { db.exec('BEGIN TRANSACTION') },
      commit() { db.exec('COMMIT') },
      rollBack() { db.exec('ROLLBACK') },
      async executeSql(sql, params = []) { db.prepare(sql).run(...params) },
      async querySql(sql) {
        const statement = db.prepare(sql)
        statement.setReturnArrays(true)
        const rows = statement.all()
        let index = -1
        return {
          goToNextRow() { return ++index < rows.length },
          getLong(i) { return rows[index][i] },
          getString(i) { return rows[index][i] },
          isColumnNull(i) { return rows[index][i] === null },
          close() { index = rows.length }
        }
      }
    }
  }
}

export const preferences = {
  async getPreferences(context, options) {
    const stores = context.stores ??= new Map()
    if (!stores.has(options.name)) stores.set(options.name, new Map())
    const values = stores.get(options.name)
    if (options.name === 'spool_snaptap_settings') context.values = values
    return {
      async getAll() { return Object.fromEntries(values) },
      async delete(key) { values.delete(key) },
      async get(key, fallback) { return values.get(key) ?? fallback },
      async put(key, value) { values.set(key, value) },
      async flush() { context.flushed = true }
    }
  }
}
