"""Build blank field paperwork. No wall-clock event generation, ADB or logging."""
from argparse import ArgumentParser
from pathlib import Path
from prepare import load, save_json, table

PLAN = [(m, pose) for m in (2, 3, 4, 5) for pose in ("正面", "侧面", "背面")]

PAGE = """<!doctype html>
<html lang="zh-CN"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>后雷达 · 静止人员试采</title>
<style>
*{box-sizing:border-box}body{margin:0;font:15px/1.65 "Microsoft YaHei",sans-serif;
color:#152b3b;background:#eef3f5}main{max-width:900px;margin:22px auto;padding:26px 34px;background:white}
header{display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap}
h1{font-size:28px;line-height:1.25;margin:4px 0 10px}h2{font-size:17px;margin:14px 0 4px}
b,small{color:#006b65}small{font-size:12px;letter-spacing:1px}
strong{display:block;color:#fff;background:#006b65;padding:7px 14px;border-radius:5px;font-size:16px}
aside{border-left:4px solid #c67818;background:#fff6e7;padding:8px 12px;margin:9px 0}
p{margin:5px 0}.sub{font-size:13px;color:#49606f}
table{width:100%;border-collapse:collapse;table-layout:fixed;font-size:14px}
th,td{padding:6px 8px;text-align:center;border:1px solid #cddadd}
th{background:#e4f3f1;font-size:13px}td:nth-child(1){background:#f2f7f9;font-weight:bold}
label{cursor:pointer;display:block}input{width:17px;height:17px;margin:0 6px 0 0;vertical-align:-3px;accent-color:#00736d}
label:has(input:checked){color:#00736d;font-weight:bold}
footer{color:#526779;border-top:1px solid #d7e3e7;margin-top:12px;padding-top:7px;font-size:12px}
@media(max-width:600px){body{font-size:14px}main{padding:16px;margin:0}h1{font-size:23px}
th,td{padding:7px 2px;font-size:13px}input{margin-right:3px}label{padding:5px 0}}
@page{size:A4;margin:14mm}
@media print{body{background:white}main{padding:0;margin:0}*{print-color-adjust:exact}
aside{border:1px solid #a26112}label,input{color:#142632}}
</style>
<main>
<header><div><small>SR71　/　后雷达　/　通道 2</small><h1>静止人员试采站位卡</h1></div>
<strong>12 段 × 60 秒</strong></header>
<p class="sub">这张卡只用于准备和勾选，不连接设备。实际记录需由采集端另行启动并确认。</p>
<aside><b>优先在固定台架上试采。</b> 使用装车雷达时，由现场负责人按矿区规程停机、隔离动力、防止误启动和溜车、隔离车流并确认人员可以进入。条件不具备时不靠近车尾，不做真人跟车试验。</aside>
<h2>01　布置场地</h2>
<p>沿后雷达朝向的中心线，以雷达中心在地面的投影为起点量距离。放好地面标记，记录安装高度和俯仰角。地面距离与报文距离可以不同。保留现场防护装备。</p>
<p class="sub">场地 __________　日期 __________　人员代号 __________　高度 __________　俯仰 __________</p>
<h2>02　每个方格单独录一段</h2>
<p>一人先站好并保持 <b>10 秒</b>，再从采集端确认开始时计 <b>60 秒</b>。自然呼吸，不刻意晃动。结束后再换姿势。朝向均相对后雷达，侧身方向全程一致并注明。</p>
<table aria-label="12段勾选表"><thead><tr><th>地面距离</th><th>正面</th><th>侧面</th><th>背面</th></tr></thead>
<tbody>ROWS</tbody></table>
<p class="sub">复选框只作临时记号，建议打印留存。净记录 12 分钟，含就位等待约 14 分钟，另留换位时间。无需一次做完。</p>
<h2>03　口述即可</h2>
<p>开始前可说“后雷达，第 01 段，2 米正面，1 人，已经站好”。另外说明实际车况、其他车辆和遮挡。结束时说明是否挪步、有人经过、无点、跳号或断流。</p>
<p>即使显示固定物、完全没有回波，也要保留原始日志。时间不确定就记为未知。人数、雷达编号和屏幕判定都不能单独证明点号对应谁。</p>
<p class="sub">异常段号及现象 __________________________________________________________</p>
<h2>04　以后补采</h2>
<p>第一轮可以只录人。后续在相同位置补固定物和无人背景，另换人员、物体和采集组做独立验证。无回波不能用作固定物样本。</p>
<footer>现场数据只留本机　·　使用 SR71-1 记录卡分段归档　·　这张卡不会控制报警或制动</footer>
</main></html>
"""


def create(capture, out):
    template = load(capture/"session.json")
    out.mkdir(parents=True, exist_ok=False)
    body, sheet = [], []
    for i, (metres, pose) in enumerate(PLAN, 1):
        code = f"{i:02}"
        if (i-1) % 3 == 0:
            body.append(f"<tr><td>{metres} 米</td>")
        body.append(f'<td><label><input type="checkbox">{code}</label></td>')
        if i % 3 == 0:
            body.append("</tr>")
        # These are unfilled drafts, not capture records or labels. IDs are intentionally blank.
        card = dict(template, 雷达编号=2, 方向="后", 时区="未知", CAN接口="",
                    场景=f"计划单人静止 {metres} 米 {pose}，实况待确认")
        save_json(out/f"{code}_采集单草稿.json", card)
        sheet.append([i, metres, pose, 10, 60] + [""]*9)
    table(out/"站位记录.csv",
          "段号 计划米 朝向 就位秒 记录秒 实际编号 同组编号 人员代号 实际人数 其他车辆 现场依据 遮挡 变化时刻 误判或漏点", sheet)
    save_json(out/"事件模板.json", load(capture/"event.json"))
    with (out/"后雷达站位卡.html").open("x", encoding="utf-8") as f:
        f.write(PAGE.replace("ROWS", "".join(body)))


if __name__ == "__main__":
    p = ArgumentParser()
    p.add_argument("capture", type=Path)
    p.add_argument("out", type=Path)
    args = p.parse_args()
    create(args.capture, args.out)
