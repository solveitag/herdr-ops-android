"""Generate screenshot-style documentation illustrations from fictional demo data.
Requires Pillow and svgpathtools, plus Noto Sans and DejaVu Sans Mono fonts.
No Android device, bridge, account, network or captures of live data required.
"""
import json
from pathlib import Path
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw, ImageFont
from svgpathtools import parse_path

HERE = Path(__file__).resolve().parent
APP = HERE.parent.parent / "app/src/main"
DEMO = json.loads((APP / "assets/demo.json").read_text())
ISSUES = {i["id"]: i for i in DEMO["issues"]}
NS = "{http://schemas.android.com/apk/res/android}"
S, W, H = 2, 390, 844
BG, TEXT, MUTED, BLUE = "#f1f4fb", "#202124", "#50565b", "#245e82"
TONES = {"blue": ("#e0eef4", "#226c92"), "red": ("#f4e5e7", "#a23e46"),
         "green": ("#e0f0e9", "#12795d"), "amber": ("#fbefda", "#996c1a")}

def font(size, bold=False, mono=False):
    name = "DejaVuSansMono.ttf" if mono else "NotoSans-Bold.ttf" if bold else "NotoSans-Regular.ttf"
    return ImageFont.truetype(name, size*S)

class Screen:
    def __init__(self, tab=None):
        self.img = Image.new("RGB", (W*S, H*S), BG)
        self.d = ImageDraw.Draw(self.img)
        self.y = 0
        self.tab = tab
        self.rect(0,0,W,28,"#dfeef4")
        self.text(195,7,"FICTIONAL DEMO · DOCUMENTATION ILLUSTRATION",11,"#224c66",True,anchor="mt")
        if tab:
            self.rect(0,28,W,116,"white")
            self.icon("ops_brand",14,41,38,brand=True)
            self.text(61,46,"Eng Ops",23,bold=True)
            self.icon("nav_search",289,49,23)
            self.icon("nav_settings",344,49,23)
            self.dot(14,101,9,"#238b70")
            self.text(29,94,"Demo",16)
            self.icon("nav_chevron",80,97,16)
            self.text(283,95,"12:00 AM",14,MUTED,anchor="rt")
            self.icon("nav_refresh",344,92,23)
            self.line(0,127,W,127,"#d1d6e1")
            self.y = 141
        else:
            self.y = 44

    def rect(self,x,y,w,h,color,r=0,outline=None):
        coords = tuple(round(n*S) for n in (x,y,x+w,y+h))
        self.d.rounded_rectangle(coords,radius=r*S,fill=color,outline=outline,width=S if outline else 1)
    def line(self,x,y,x2,y2,color,width=1):
        self.d.line(tuple(round(n*S) for n in (x,y,x2,y2)),fill=color,width=width*S)
    def text(self,x,y,value,size=16,color=TEXT,bold=False,anchor="lt",mono=False):
        self.d.text((round(x*S),round(y*S)),str(value),fill=color,font=font(size,bold,mono),anchor=anchor)
    def width(self,value,size=16,bold=False):
        return font(size,bold).getlength(value)/S
    def wrap(self,x,y,value,max_width,size=16,color=TEXT,bold=False):
        lines, line = [], ""
        for word in value.split():
            test = f"{line} {word}".strip()
            if line and self.width(test,size,bold) > max_width:
                lines.append(line); line = word
            else: line = test
        if line: lines.append(line)
        for i, line in enumerate(lines): self.text(x,y+i*(size+5),line,size,color,bold)
        return y+len(lines)*(size+5)

    def dot(self,x,y,d,color):
        self.d.ellipse((x*S,y*S,(x+d)*S,(y+d)*S),fill=color)
    def icon(self,name,x,y,size,color=TEXT,brand=False):
        vector = ET.parse(APP/"res/drawable"/f"ic_{name}.xml").getroot()
        viewport = float(vector.get(NS+"viewportWidth"))
        for item in vector.findall("path"):
            path = parse_path(item.get(NS+"pathData"))
            fill = item.get(NS+"fillColor","none")
            for sub in path.continuous_subpaths():
                points = []
                for segment in sub:
                    count = max(2, int(segment.length(error=1e-3)*size/viewport*1.4))
                    for i in range(count+1):
                        p = segment.point(i/count)
                        points.append(((x+p.real*size/viewport)*S,(y+p.imag*size/viewport)*S))
                if brand and fill.startswith("#"):
                    self.d.polygon(points,fill=fill)
                if item.get(NS+"strokeColor"):
                    self.d.line(points,fill=color,width=max(1,round(float(item.get(NS+"strokeWidth","1"))*size/viewport*S)),joint="curve")

    def title(self,label,count=""):
        self.text(14,self.y,label,20,bold=True)
        if count: self.text(376,self.y+3,count,13,MUTED,anchor="rt")
        self.y += 34

    def picker(self,label):
        self.rect(14,self.y,362,40,"white",8,"#c4cbd1")
        self.text(26,self.y+12,label,15)
        self.icon("nav_chevron",345,self.y+11,18,MUTED)
        self.y+=50

    def tag(self,x,y,label,tone,align="left"):
        bg,fg=TONES[tone]; w=self.width(label,12)+23
        if align=="right": x -= w
        self.rect(x,y,w,23,bg,7); self.dot(x+7,y+9,6,fg)
        self.text(x+17,y+5,label,12,fg)

    def btn(self,label,x=26,y=None,w=338):
        y = self.y if y is None else y
        self.rect(x,y,w,37,"white",19,"#7e898e")
        self.text(x+w/2,y+10,label,15,BLUE,anchor="mt")

    def board_card(self):
        y=self.y; issue=ISSUES["ENG-102"]
        self.rect(14,y,362,142,"white",12)
        self.text(27,y+13,issue["id"],15,MUTED,True)
        self.tag(363,y+10,"Urgent","red","right")
        self.wrap(27,y+42,issue["title"],330,16,TEXT,True)
        self.text(27,y+70,"Atlas · In Progress",14,MUTED)
        self.wrap(27,y+98,"Engineering Coordinator · Working",330,14,BLUE)
        self.y+=152

    def agent(self,a):
        state,tone={"working":("Working","blue"),"blocked":("Needs you","red"),"done":("Done","green")}[a["state"]]
        issue=ISSUES[a["ticket"]]; y=self.y
        title_y=y+14; height=224 if a["attention"] else 187
        self.rect(14,y,362,height,"white",12)
        if tone=="blue": self.d.arc((27*S,title_y*S,40*S,(title_y+13)*S),45,320,fill=TONES[tone][1],width=2*S)
        else: self.dot(29,title_y+3,9,TONES[tone][1])
        self.text(48,title_y,a["name"],17,bold=True)
        self.text(27,y+43,a["app"],14,MUTED)
        self.tag(363,y+38,state,tone,"right")
        self.text(27,y+72,issue["id"],15,MUTED,True)
        nxt=self.wrap(27,y+97,issue["title"]+" · "+issue["status"],335,15)
        if a["attention"]:
            self.tag(27,nxt+2,a["attention"],tone)
            nxt+=31
        self.btn("View terminal",y=nxt+3)
        if a["attention"]:
            self.text(27,nxt+48,"Demo request. No action available.",13,MUTED)
        self.y+=height+10

    def pr(self):
        y=self.y; p=DEMO["prs"][0]
        self.rect(14,y,362,142,"white",12); self.text(27,y+15,f'#{p["number"]}',15,MUTED,True)
        self.tag(363,y+11,"Open","green","right")
        self.text(27,y+42,p["title"],16,bold=True)
        self.text(27,y+68,p["project"]+" · "+p["ticket"],14,MUTED)
        self.tag(27,y+91,"CI: pending","amber")
        self.text(27,y+120,"Review required",13,"#a23e46")
        self.y+=152

    def detail_button(self):
        self.btn("View details",14,self.y,362)
        self.y+=48

    def save(self,name):
        if self.tab:
            top=H-75
            self.rect(0,top,W,75,"#f6f8fa");self.line(0,top,W,top,"#e0e5ea")
            for i,(title,glyph,count) in enumerate((("Board","board",""),("Agents","agents","3"),("PRs","pull",""),("Alerts","alerts","2"))):
                cx=48.75+i*97.5; tint=BLUE if title==self.tab else MUTED
                if title==self.tab: self.rect(cx-33,top+8,66,32,"#dcecf8",17)
                self.icon("nav_"+glyph,cx-12,top+12,24,tint)
                if count:
                    self.dot(cx+11,top+8,15,"#b53132" if title=="Alerts" else "#dcecf8")
                    self.text(cx+18.5,top+10,count,10,"white" if title=="Alerts" else BLUE,True,anchor="mt")
                self.text(cx,top+47,title,14,tint,anchor="mt")
        self.img.quantize(colors=128).save(HERE/f"{name}.png",optimize=True)

working,blocked,done=DEMO["agents"]
s=Screen("Board"); s.title("Board","5 tickets"); s.picker("All projects"); s.picker("Active 1"); s.title("In Progress","1"); s.board_card(); s.save("board")
s=Screen("Agents"); s.title("Agents","3"); s.title("Needs attention","1"); s.agent(blocked); s.title("Working","1"); s.agent(working); s.title("Done","1"); s.agent(done); s.save("agents")
s=Screen("PRs"); s.title("Pull requests","1 open"); s.picker("All projects"); s.pr(); s.save("pull-requests")
s=Screen("Alerts"); s.title("Attention Center","2"); s.title("Agents needing attention","1"); s.agent(blocked); s.detail_button(); s.title("Pull requests","1"); s.pr(); s.detail_button(); s.save("attention")
s=Screen("Alerts"); s.text(14,s.y,"Back to all alerts",15,BLUE);s.y+=32;s.title("Attention details");s.agent(blocked);s.save("attention-details")
s=Screen(); s.text(14,46,"Engineering Coordinator",22,bold=True);s.text(376,53,"Close",15,BLUE,anchor="rt")
s.text(14,79,"Codex · Working",15);s.text(14,117,"Read-only terminal preview",16,bold=True)
s.text(14,147,"Screenshots enabled in app",15,MUTED);s.text(14,178,"Ticket: ENG-102",15);s.text(14,208,"Demo screen",15,MUTED)
s.rect(14,240,362,514,"#101820")
for i,line in enumerate(("Example agent (fictional)","","> Checking project changes","  Reading example files","  Running fictional tests","","  3 tests passed","  Preparing summary")):
    s.text(25,255+24*i,line,14,"#dce8ef",mono=True)
s.wrap(14,773,"Current screen only. No keyboard or command input.",362,15);s.save("terminal")
