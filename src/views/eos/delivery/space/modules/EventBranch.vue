<template>
  <ol :class="diagram ? 'diagram' : 'branch'">
    <li v-for="node in nodes" :key="node.id" class="branch-item">
      <article v-if="diagram" :class="['event-card', node.status, { context: node.contextOnly }]">
        <button type="button" class="event-info" :aria-label="'查看节点详情：' + node.nodeName" @click="$emit('inspect', node)">
          <span class="card-meta">
            <span class="category" :title="node.eventType"><a-icon :type="icon(node.eventType)" /> {{ node.eventType }}</span>
            <span :class="['status', node.status]">{{ labels[node.status] }}</span>
          </span>
          <strong :title="node.nodeName">{{ node.nodeName }}</strong>
          <time><a-icon type="clock-circle" /> {{ node.eventAt }}</time>
        </button>
        <button v-if="canManage" type="button" class="add-child" :aria-label="'为' + node.nodeName + '新增子节点'" @click="$emit('add', node)">
          <a-icon type="plus" /> 子节点
        </button>
        <button
          v-if="node.children.length"
          type="button"
          class="fold"
          :aria-label="(collapsed.includes(node.id) ? '展开' : '收起') + node.nodeName"
          :aria-expanded="String(!collapsed.includes(node.id))"
          @click="$emit('toggle', node.id)"
        ><a-icon :type="collapsed.includes(node.id) ? 'plus' : 'minus'" /> {{ node.children.length }}</button>
      </article>
      <template v-else>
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
      </template>
      <event-branch
        v-if="node.children.length && !collapsed.includes(node.id)"
        :diagram="diagram"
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
  props: { nodes: { type: Array, required: true }, diagram: Boolean, canManage: Boolean, collapsed: { type: Array, required: true } },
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
.branch > .branch-item {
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
.diagram {
  position: relative;
  display: flex;
  justify-content: center;
  margin: 0;
  padding: 26px 0 0;
  list-style: none;
  &::before {
    content: '';
    position: absolute;
    left: 50%;
    top: 0;
    height: 26px;
    border-left: 2px solid var(--connector);
  }
  > .branch-item {
    display: flex;
    flex-direction: column;
    align-items: center;
    position: relative;
    padding-top: 20px;
    &::before, &::after {
      content: '';
      position: absolute;
      top: 0;
      width: 50%;
      height: 20px;
      border-top: 2px solid var(--connector);
    }
    &::before { right: 50%; }
    &::after { left: 50%; border-left: 2px solid var(--connector); }
    &:first-child::before { display: none; }
    &:first-child::after { border-top-left-radius: 10px; }
    &:last-child::before { border-right: 2px solid var(--connector); border-top-right-radius: 10px; margin-right: -2px; width: calc(50% + 2px); }
    &:last-child::after { display: none; }
    &:only-child::after { display: block; border-top: 0; border-radius: 0; }
  }
}
.event-card {
  --accent: #91a4b9;
  position: relative;
  width: 220px;
  margin: 0 10px;
  border: 1px solid #d6e1eb;
  border-top: 3px solid var(--accent);
  border-radius: 10px;
  background: white;
  box-shadow: 0 3px 8px rgba(44, 76, 103, .06);
  &.doing { --accent: #448bdd; }
  &.done { --accent: #0ba38f; }
  &.context { border-style: dashed; background: #f4f7fa; }
  &:hover, &:focus-within { border-color: var(--accent); box-shadow: 0 4px 14px rgba(44, 76, 103, .12); }
  button { cursor: pointer; }
  .event-info { display: block; width: 100%; padding: 12px 12px 19px; border: 0; border-radius: inherit; background: transparent; text-align: left; }
  .card-meta { display: flex; align-items: center; justify-content: space-between; gap: 6px; font-size: 12px; color: #546a80; }
  .status { padding: 2px 7px; }
  .status::before { margin-right: 4px; }
  strong, .category { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  strong { margin: 6px 0; font-size: 15px; font-weight: 600; color: #23394d; }
  time { display: block; color: #60768a; font-size: 12px; line-height: 20px; font-variant-numeric: tabular-nums; }
  .add-child, .fold { font-size: 12px; color: var(--umm-link, #007c70); background: white; }
  .add-child { position: absolute; right: 8px; bottom: 17px; border: 0; border-radius: 4px; padding: 2px 4px; line-height: 20px; }
  .fold {
    position: absolute;
    left: 50%;
    bottom: 0;
    z-index: 1;
    transform: translate(-50%, 50%);
    min-width: 42px;
    height: 23px;
    border: 1px solid #bad3d7;
    border-radius: 14px;
  }
  .add-child:hover, .fold:hover { background: var(--umm-primary-soft, #e4f8f5); }
}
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
