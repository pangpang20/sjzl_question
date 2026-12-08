<script setup lang="ts">
export interface ColumnDef {
  prop: string
  label: string
  width?: number | string
  minWidth?: number | string
  align?: 'left' | 'center' | 'right'
}

withDefaults(
  defineProps<{
    columns: ColumnDef[]
    rows: Record<string, unknown>[]
    loading?: boolean
    rowKey?: string
    emptyText?: string
    searchPlaceholder?: string
    selectable?: boolean
  }>(),
  { loading: false, rowKey: 'id', emptyText: '暂无数据', searchPlaceholder: '搜索…', selectable: false }
)

const emit = defineEmits<{ search: [keyword: string]; create: [] }>()
</script>

<template>
  <section class="crud-table">
    <div class="crud-table__bar">
      <el-input
        :placeholder="searchPlaceholder"
        clearable
        class="crud-table__search"
        @change="(value: string) => emit('search', value)"
      />
      <div class="crud-table__tools">
        <slot name="toolbar" />
      </div>
    </div>
    <el-table :data="rows" v-loading="loading" :row-key="rowKey" border stripe size="default">
      <el-table-column v-if="selectable" type="selection" width="44" />
      <el-table-column v-for="column in columns" :key="column.prop" :prop="column.prop" :label="column.label"
        :width="column.width" :min-width="column.minWidth" :align="column.align ?? 'left'" show-overflow-tooltip>
        <template #default="{ row }">
          <slot name="cell" :row="row" :column="column" :value="row[column.prop]">
            {{ row[column.prop] ?? '—' }}
          </slot>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="220" fixed="right">
        <template #default="{ row }">
          <slot name="actions" :row="row" />
        </template>
      </el-table-column>
      <template #empty>
        <el-empty :description="emptyText" :image-size="80" />
      </template>
    </el-table>
  </section>
</template>

<style scoped>
.crud-table {
  background: #fff;
  border: 1px solid #e8ecf1;
  border-radius: 10px;
  padding: 14px 16px 6px;
}
.crud-table__bar {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}
.crud-table__search {
  max-width: 320px;
}
.crud-table__tools {
  display: flex;
  gap: 8px;
}
</style>