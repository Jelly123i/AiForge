<template>
  <div class="dashboard">
    <PageHeader kicker="SECURITY OVERVIEW" title="安全态势总览" description="聚合全域告警、资产与接口运行数据，持续洞察风险变化">
      <div class="range-chip"><el-icon><Calendar /></el-icon><span>近 7 天</span><el-icon><ArrowDown /></el-icon></div>
      <el-button class="premium-button" :loading="loading" @click="load"><el-icon><Refresh /></el-icon>刷新数据</el-button>
    </PageHeader>

    <section class="posture panel">
      <div class="risk-score"><span>0</span><div><small>当前风险指数</small><strong>安全态势稳定</strong></div></div>
      <div class="posture-copy">
        <span class="running"><i></i>实时分析引擎运行中</span>
        <h2>全域安全态势处于可控范围</h2>
        <p>当前未检测到高危及严重告警，平台正在持续监测已接入设备与 API 数据源。</p>
      </div>
      <div class="posture-stats">
        <div><small>数据源</small><strong>{{ number(data.deviceCount) }}</strong><em>已纳管设备</em></div>
        <div><small>处置率</small><strong>{{ resolutionRate }}<sup>%</sup></strong><em>今日告警</em></div>
        <div><small>引擎状态</small><strong class="online">在线</strong><em>实时采集</em></div>
      </div>
    </section>

    <section class="cards">
      <article v-for="item in cards" :key="item.label" class="panel panel-hover metric-card" :style="{ '--tone': item.color, '--tone-soft': item.soft }">
        <div class="metric-top"><span class="metric-icon"><el-icon><component :is="item.icon" /></el-icon></span><span class="metric-code">{{ item.code }}</span></div>
        <div class="metric-value">{{ number(item.value) }}</div>
        <p>{{ item.label }}</p>
        <div class="mini-bars"><i v-for="height in item.bars" :key="height" :style="{ height: `${height}%` }"></i></div>
      </article>
    </section>

    <section class="grid primary-grid">
      <article class="panel chart-panel">
        <PanelHead title="近 7 天告警趋势" subtitle="ALERT ACTIVITY"><span class="legend"><i></i>告警数量</span></PanelHead>
        <EChart :option="trendOption" />
      </article>
      <article class="panel chart-panel severity">
        <PanelHead title="风险等级构成" subtitle="SEVERITY MATRIX"><span class="total-badge">TOTAL {{ levelTotal }}</span></PanelHead>
        <div v-if="levelTotal" class="severity-chart"><EChart :option="levelOption" /></div>
        <LuxEmpty v-else title="暂无风险告警" description="接入告警数据后自动生成风险画像" />
        <div class="severity-legend"><span v-for="item in severityLegend" :key="item.key"><i :style="{ background:item.color }"></i>{{ item.name }}<b>{{ data.levelDistribution?.[item.key] || 0 }}</b></span></div>
      </article>
    </section>

    <section class="grid bottom-grid">
      <article class="panel chart-panel"><PanelHead title="高频告警类型" subtitle="TOP ATTACK VECTORS" /><EChart v-if="hasTypes" :option="typeOption" /><LuxEmpty v-else title="暂无告警类型统计" description="告警归一化后将在此呈现 Top 5" /></article>
      <article class="panel chart-panel"><PanelHead title="厂商告警贡献" subtitle="VENDOR DISTRIBUTION" /><EChart v-if="hasVendors" :option="vendorOption" /><LuxEmpty v-else title="暂无厂商告警数据" description="注册并启用厂商 API 后开始聚合" /></article>
    </section>
  </div>
</template>

<script setup>
import { ArrowDown, BellFilled, Calendar, Connection, Monitor, Refresh, WarningFilled } from '@element-plus/icons-vue'
import { computed, defineComponent, h, onMounted, ref } from 'vue'
import { getDashboard } from '../../api/alert'
import EChart from '../../components/EChart.vue'
import LuxEmpty from '../../components/LuxEmpty.vue'
import PageHeader from '../../components/PageHeader.vue'

const PanelHead = defineComponent({
  props: ['title', 'subtitle'],
  setup: (props, { slots }) => () => h('div', { class:'panel-head' }, [
    h('div', null, [h('strong', null, props.title), h('small', null, props.subtitle)]),
    slots.default?.()
  ])
})
const loading = ref(false)
const data = ref({ levelDistribution:{}, trend:{}, topAlertTypes:{}, topVendors:{} })
const number = value => Number(value || 0).toLocaleString()
const resolutionRate = computed(() => {
  const total = Number(data.value.todayTotal || 0)
  return total ? Math.round(((total - Number(data.value.unhandled || 0)) / total) * 100) : 100
})
const cards = computed(() => [
  { label:'今日告警总数', code:'ALERTS / 24H', value:data.value.todayTotal, color:'#5b55e7', soft:'#efefff', icon:BellFilled, bars:[24,40,35,52,46,72,61,86,58,42] },
  { label:'高危及严重告警', code:'HIGH RISK', value:data.value.highRisk, color:'#d95b68', soft:'#fff0f2', icon:WarningFilled, bars:[18,28,22,36,29,54,42,46,31,25] },
  { label:'待处理告警', code:'UNRESOLVED', value:data.value.unhandled, color:'#d9922f', soft:'#fff7e9', icon:Connection, bars:[42,38,48,44,52,46,56,49,42,36] },
  { label:'活跃安全设备', code:'ACTIVE ASSETS', value:data.value.deviceCount, color:'#27a875', soft:'#eaf8f2', icon:Monitor, bars:[36,43,49,45,58,62,68,73,78,84] }
])
const severityLegend = [
  { key:'CRITICAL', name:'严重', color:'#d95b68' }, { key:'HIGH', name:'高危', color:'#ef856d' },
  { key:'WARNING', name:'中危', color:'#e7ad4f' }, { key:'INFO', name:'低危', color:'#36aa7d' }
]
const levelTotal = computed(() => Object.values(data.value.levelDistribution || {}).reduce((sum, value) => sum + Number(value), 0))
const hasTypes = computed(() => Object.keys(data.value.topAlertTypes || {}).length > 0)
const hasVendors = computed(() => Object.keys(data.value.topVendors || {}).length > 0)
const axis = {
  axisLine:{ lineStyle:{ color:'#e8e9ee' } }, axisLabel:{ color:'#9498a3', fontSize:10 },
  axisTick:{ show:false }, splitLine:{ lineStyle:{ color:'#f0f1f4', type:'dashed' } }
}
const tooltip = { backgroundColor:'#fff', borderColor:'#e4e5ea', textStyle:{ color:'#3f4350' }, extraCssText:'box-shadow:0 10px 28px rgba(30,31,45,.1)' }
const trendOption = computed(() => ({
  animationDuration:900, tooltip:{ ...tooltip, trigger:'axis' }, grid:{ left:46,right:24,top:28,bottom:34 },
  xAxis:{ ...axis,type:'category',boundaryGap:false,data:Object.keys(data.value.trend || {}) }, yAxis:{ ...axis,type:'value',minInterval:1 },
  series:[{ type:'line',smooth:.42,symbol:'circle',symbolSize:7,data:Object.values(data.value.trend || {}),
    lineStyle:{ color:'#5b55e7',width:2.5 }, itemStyle:{ color:'#fff',borderColor:'#5b55e7',borderWidth:2 },
    areaStyle:{ color:{ type:'linear',x:0,y:0,x2:0,y2:1,colorStops:[{offset:0,color:'rgba(91,85,231,.18)'},{offset:1,color:'rgba(91,85,231,0)'}] } } }]
}))
const levelOption = computed(() => ({
  animationDuration:900,tooltip:{ ...tooltip,trigger:'item' },series:[{ type:'pie',radius:['56%','76%'],center:['50%','50%'],padAngle:3,label:{show:false},itemStyle:{borderRadius:4},
    data:severityLegend.map(item => ({ name:item.name,value:data.value.levelDistribution?.[item.key] || 0,itemStyle:{color:item.color} })) }]
}))
const barOption = (source, color) => ({
  animationDuration:800,tooltip:{...tooltip,trigger:'axis'},grid:{left:96,right:28,top:18,bottom:26},
  xAxis:{...axis,type:'value',minInterval:1},yAxis:{...axis,type:'category',inverse:true,data:Object.keys(source || {}),axisLine:{show:false}},
  series:[{type:'bar',barWidth:10,data:Object.values(source || {}),showBackground:true,backgroundStyle:{color:'#f3f3f7',borderRadius:5},itemStyle:{color,borderRadius:[0,5,5,0]}}]
})
const typeOption = computed(() => barOption(data.value.topAlertTypes, '#5b55e7'))
const vendorOption = computed(() => barOption(data.value.topVendors, '#36aa7d'))
const load = async () => { loading.value = true; try { data.value = await getDashboard() } finally { loading.value = false } }
onMounted(load)
</script>

<style scoped lang="scss">
.range-chip { height:38px;display:flex;align-items:center;gap:8px;padding:0 12px;border:1px solid var(--line);border-radius:7px;color:#737783;background:#fff;font-size:10px; }
.posture { min-height:132px;display:grid;grid-template-columns:240px 1fr 420px;align-items:center;padding:22px 28px;margin-bottom:16px; }
.risk-score { display:flex;align-items:center;gap:15px;border-right:1px solid #ececf1;>span{width:64px;height:64px;display:grid;place-items:center;border:7px solid #e9f7f1;border-radius:50%;color:#229d6d;background:#fff;font:20px monospace}div{display:flex;flex-direction:column;gap:5px}small{color:#9b9ea8;font-size:9px}strong{color:#4d5260;font-size:12px;font-weight:550} }
.posture-copy { padding:0 30px;.running{display:flex;align-items:center;gap:7px;color:#269d70;font-size:9px;i{width:6px;height:6px;border-radius:50%;background:#32ad7c}}h2{margin:8px 0 5px;color:#1c1e28;font-size:17px;font-weight:620}p{margin:0;color:#8b8f9a;font-size:10px} }
.posture-stats { display:grid;grid-template-columns:repeat(3,1fr);>div{display:flex;flex-direction:column;gap:4px;padding-left:22px;border-left:1px solid #ececf1}small{color:#a1a4ad;font-size:8px}strong{color:#252833;font:20px monospace}sup{color:#8b8f9a;font-size:9px}em{color:#a0a3ad;font-size:8px;font-style:normal}.online{color:#27a875;font:600 12px Inter} }
.cards { display:grid;grid-template-columns:repeat(4,1fr);gap:14px;margin-bottom:14px; }
.metric-card { min-height:158px;padding:18px 19px;overflow:hidden; }
.metric-top { display:flex;align-items:center;justify-content:space-between; }
.metric-icon { width:34px;height:34px;display:grid;place-items:center;border-radius:9px;color:var(--tone);background:var(--tone-soft); }
.metric-code { color:#a4a7b1;font:7px Inter;letter-spacing:.14em; }
.metric-value { margin-top:15px;color:#1b1d27;font:28px/1 monospace;font-weight:550; }
.metric-card p { margin:7px 0 0;color:#7c808c;font-size:10px; }
.mini-bars { height:25px;position:absolute;right:18px;bottom:17px;display:flex;align-items:flex-end;gap:3px;opacity:.42;i{width:3px;min-height:3px;border-radius:3px 3px 0 0;background:var(--tone)} }
.grid { display:grid;gap:14px;margin-bottom:14px; }
.primary-grid { grid-template-columns:minmax(0,1.8fr) minmax(330px,.72fr); }
.bottom-grid { grid-template-columns:1fr 1fr;margin-bottom:0; }
.chart-panel { height:330px;padding:18px 20px 14px; }
.chart-panel > .chart { height:calc(100% - 42px); }
:deep(.panel-head) { height:42px;display:flex;align-items:flex-start;justify-content:space-between; }
:deep(.panel-head > div) { display:flex;flex-direction:column;gap:4px; }
:deep(.panel-head strong) { color:#343741;font-size:12px;font-weight:600; }
:deep(.panel-head small) { color:#a4a7b1;font:7px Inter;letter-spacing:.14em; }
.legend { display:flex;align-items:center;gap:6px;color:#8f939e;font-size:8px;i{width:14px;height:2px;background:#5b55e7} }
.total-badge { padding:4px 7px;border:1px solid #e7e7ee;border-radius:4px;color:#9699a3;background:#fafafd;font:7px Inter;letter-spacing:.08em; }
.severity-chart { height:205px; }
.severity-legend { display:grid;grid-template-columns:1fr 1fr;gap:7px 14px;padding:0 5px;span{display:flex;align-items:center;color:#838793;font-size:8px}i{width:5px;height:5px;margin-right:6px;border-radius:50%}b{margin-left:auto;color:#595e6b;font:9px monospace;font-weight:400} }
</style>
