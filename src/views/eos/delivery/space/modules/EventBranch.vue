<template>
  <ol class="branch">
    <li v-for="node in nodes" :key="node.id" class="branch-item">
      <div class="marker">
        <button
          v-if="node.children.length"
          type="button"
          :aria-label="(collapsed.includes(node.id) ? '展开' : '收起') + node.nodeName"
          :aria-expanded="String(!collapsed.includes(node.id))"
          @click="$emit('toggle', node.id)"
        ><a-icon :type="collapsed.includes(node.id) ? 'plus' : 'minus'" /></button>
        <i v-else :class="['pin', node.status]" />
      </div>
      <article :class="['node', node.status, { context: node.contextOnly }]">
        <span class="symbol" :class="{ risk: node.eventType === '风险异常' }">
          <a-icon :type="icon(node.eventType)" />
        </span>
        <div class="body">
          <div class="title-line">
            <strong>{{ node.nodeName }}</strong>
            <span class="type">{{ node.eventType }}</span>
            <span v-if="node.contextOnly" class="muted">上级节点</span>
          </div>
          <div class="details">
            <time><a-icon type="clock-circle" /> {{ node.eventAt }}</time>
            <span v-if="node.creatorName">{{ node.creatorName }} 录入</span>
            <span v-if="node.childCount">{{ node.childCount }} 个子节点</span>
          </div>
          <p v-if="node.remark && !node.contextOnly">{{ node.remark }}</p>
        </div>
        <span :class="['status', node.status]">{{ labels[node.status] }}</span>
        <div v-if="canManage" class="actions">
          <button type="button" @click="$emit('add', node)"><a-icon type="plus" /> 子节点</button>
          <button type="button" @click="$emit('edit', node)">编辑</button>
          <button
            type="button"
            class="remove"
            :disabled="node.childCount > 0"
            :title="node.childCount ? '请先移走或删除子节点' : '删除节点'"
            @click="$emit('remove', node)"
          >删除</button>
        </div>
      </article>
      <event-branch
        v-if="node.children.length && !collapsed.includes(node.id)"
        :nodes="node.children"
        :can-manage="canManage"
        :collapsed="collapsed"
        v-on="$listeners"
      />
    </li>
  </ol>
</template>

<script>
import { states, eventIcons } from './projectEvents.js'

export default {
  name: 'EventBranch',
  props: { nodes: { type: Array, required: true }, canManage: Boolean, collapsed: { type: Array, required: true } },
  data: () => ({ labels: Object.fromEntries(states.map(item => [item.value, item.label])) }),
  methods: {
    icon(type) { return Object.prototype.hasOwnProperty.call(eventIcons, type) ? eventIcons[type] : 'calendar' }
  }
}
</script>

<style lang="less" scoped>
.branch {
  --step: 38px;
  --line: #c7ddde;
  list-style: none;
  margin: 0;
  padding: 0;
  min-width: 0;
}
.branch-item {
  position: relative;
  padding: 0 0 12px var(--step);
  &::before, &::after { position: absolute; content: ''; left: 12px; }
  &::before { top: 0; bottom: 0; border-left: 1px solid var(--line); }
  &:last-child::before { bottom: auto; height: 30px; }
  &::after { top: 30px; width: calc(var(--step) - 12px); border-top: 1px solid var(--line); }
  > .branch { margin: 0 0 -12px 0; padding-top: 12px; }
  > .branch > :first-child::before { top: -12px; }
  > .branch > :only-child::before { height: 42px; }
}
.tree-root > :first-child::before { top: 30px; }
.tree-root > :only-child::before { display: none; }
.marker {
  position: absolute;
  top: 18px;
  left: 0;
  width: 25px;
  height: 25px;
  display: grid;
  place-items: center;
  z-index: 1;
  button {
    background: white;
    color: #237a78;
    border: 1px solid #b3d7d4;
    border-radius: 7px;
    padding: 0;
    width: 23px;
    height: 23px;
    font-size: 12px;
    cursor: pointer;
    &:hover { background: #e6f8f5; }
  }
}
.pin { width: 13px; height: 13px; background: #92a5b9; border: 2px solid white; box-shadow: 0 0 0 1px #cddde6; border-radius: 50%; }
.pin.doing { background: #3682d8; }
.pin.done { background: #0ba38f; }
.node {
  display: grid;
  min-width: 460px;
  grid-template-columns: 38px minmax(0, 1fr) auto auto;
  align-items: start;
  gap: 10px 16px;
  padding: 14px 18px;
  background: #fff;
  border: 1px solid #e0e9ee;
  border-radius: 10px;
  transition: border-color .15s, box-shadow .15s;
  &:hover { border-color: #acd9d6; box-shadow: 0 3px 12px rgba(32, 79, 95, .06); }
  &.context { background: #f8fafb; border-style: dashed; }
}
.symbol { width: 38px; height: 38px; border-radius: 10px; display: grid; place-items: center; color: #607794; background: #f0f4f8; font-size: 18px; }
.doing .symbol, .status.doing { color: #236aba; background: #edf5ff; }
.done .symbol, .status.done { color: #087f70; background: #e4f8f3; }
.node .symbol.risk { color: #c16a16; background: #fff3df; }
.title-line, .details, .actions { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; }
.title-line strong { font-size: 15px; font-weight: 600; color: #263d51; overflow-wrap: anywhere; }
.type { padding: 1px 7px; border: 1px solid #dce5ec; border-radius: 5px; font-size: 12px; color: #536980; overflow-wrap: anywhere; }
.details, .muted { font-size: 12px; color: #697e92; }
.details { margin-top: 5px; font-variant-numeric: tabular-nums; }
.body p { margin: 9px 0 0; color: #4e6477; font-size: 13px; white-space: pre-wrap; overflow-wrap: anywhere; }
.status { padding: 4px 10px; border-radius: 20px; color: #596d82; background: #f0f4f8; font-size: 12px; white-space: nowrap; }
.status::before { content: ''; display: inline-block; margin: 0 6px 2px 0; width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.actions button { padding: 4px 0; font-size: 13px; background: transparent; border: 0; color: var(--umm-link, #00877b); cursor: pointer; }
.actions .remove { color: #b34848; }
.actions button:disabled { color: #9faebc; cursor: not-allowed; }
.actions button:enabled:hover { text-decoration: underline; }
@media(max-width: 1000px) {
  .node { grid-template-columns: 38px minmax(0, 1fr) auto; }
  .actions { grid-column-start: 2; grid-column-end: -1; }
}
@media(max-width: 650px) {
  .branch { --step: 24px; }
  .node { min-width: 218px; grid-template-columns: minmax(0, 1fr) auto; gap: 8px; padding: 12px; }
  .symbol { display: none; }
  .actions { grid-column-start: 1; }
}
</style>
