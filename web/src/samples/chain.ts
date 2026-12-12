/**
 * 样例链路 chain_id：同一浏览器会话内 A→E 共用，保证上下游样例数据衔接一致。
 *
 * 链路状态由后端按 chain_id 维护；前端只负责生成与携带标识，不保存链路数据。
 */
const CHAIN_KEY = 'sjzl.sample.chain'

function createChainId(): string {
  return `web-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}

/** 当前会话的链路标识（不存在则创建）。 */
export function currentChainId(): string {
  try {
    const existing = sessionStorage.getItem(CHAIN_KEY)
    if (existing) return existing
    const created = createChainId()
    sessionStorage.setItem(CHAIN_KEY, created)
    return created
  } catch {
    /* 非浏览器环境（测试/隐私模式）退化为内存级标识 */
    return createChainId()
  }
}

/** 重置链路：从 A 重新走一遍样例时使用。 */
export function resetChainId(): string {
  try {
    sessionStorage.removeItem(CHAIN_KEY)
  } catch {
    /* 忽略 */
  }
  return currentChainId()
}