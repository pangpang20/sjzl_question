<script setup lang="ts">
import { computed } from 'vue'

export interface FieldDef {
  prop: string
  label: string
  type?: 'text' | 'number' | 'textarea' | 'select'
  options?: { label: string; value: string | number }[]
  required?: boolean
  placeholder?: string
  rows?: number
  min?: number
  max?: number
  step?: number
  span?: number
}

const props = withDefaults(
  defineProps<{
    modelValue: boolean
    title: string
    fields: FieldDef[]
    form: Record<string, unknown>
    submitting?: boolean
    width?: string
  }>(),
  { submitting: false, width: '560px' }
)

const emit = defineEmits<{ 'update:modelValue': [value: boolean]; submit: [] }>()

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value)
})
</script>

<template>
  <el-dialog v-model="visible" :title="title" :width="width" destroy-on-close>
    <el-form :model="form" label-width="110px" label-position="right">
      <el-row :gutter="16">
        <el-col v-for="field in fields" :key="field.prop" :span="field.span ?? 24">
          <el-form-item :label="field.label" :required="field.required">
            <el-input
              v-if="!field.type || field.type === 'text'"
              v-model="form[field.prop]"
              :placeholder="field.placeholder"
              clearable
            />
            <el-input
              v-else-if="field.type === 'textarea'"
              v-model="form[field.prop]"
              type="textarea"
              :rows="field.rows ?? 3"
              :placeholder="field.placeholder"
            />
            <el-input-number
              v-else-if="field.type === 'number'"
              v-model="form[field.prop]"
              :min="field.min ?? 0"
              :max="field.max"
              :step="field.step ?? 1"
              controls-position="right"
              style="width: 100%"
            />
            <el-select v-else-if="field.type === 'select'" v-model="form[field.prop]" style="width: 100%">
              <el-option v-for="option in field.options ?? []" :key="option.value" :label="option.label"
                :value="option.value" />
            </el-select>
          </el-form-item>
        </el-col>
      </el-row>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="emit('submit')">提交</el-button>
    </template>
  </el-dialog>
</template>