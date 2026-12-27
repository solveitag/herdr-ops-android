"""Generate fictional Android documentation illustrations, never a live capture."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont
HERE=Path(__file__).resolve().parent
BG,TEXT,MUTED,BLUE="#eef2f8","#202631","#596577","#235b96"
def text(x,y,s,size=16,color=TEXT,bold=False):
    draw.text((x,y),s,font=ImageFont.truetype("DejaVuSans-Bold.ttf" if bold else "DejaVuSans.ttf",size),fill=color)
def box(x,y,w,h,fill="white",stroke="#c2cbd9",r=10):
    draw.rounded_rectangle((x,y,x+w,y+h),r,fill,stroke)
def screen(tab):
    global im,draw
    im=Image.new("RGB",(390,844),BG);draw=ImageDraw.Draw(im)
    box(0,0,390,30,"#d8e9f8",None,0)
    text(12,8,"FICTIONAL DEMO / ILLUSTRATION",13,BLUE,True)
    text(18,48,"Eng Ops",25,bold=True);text(294,56,"Demo",16,BLUE,True)
    text(18,90,"v0.1.25",14,MUTED)
    box(0,769,390,75,"white",None,0)
    for i,t in enumerate(("Home","Board","Agents","PRs","Alerts")):
        if tab==t: box(78*i+5,782,68,48,"#d8e9fa",None,12)
        text(78*i+10,799,t,14,BLUE if t==tab else MUTED,tab==t)
def filter(y,label):
    box(14,y,362,45)
    text(26,y+13,label,16)
def card(y,ticket,title,sub,labels):
    box(14,y,362,120)
    text(28,y+12,ticket,14,MUTED)
    text(28,y+35,title,16,bold=True)
    text(28,y+60,sub,14,MUTED);text(28,y+88,labels,14,BLUE)
def save(name):
    im.resize((780,1688),Image.Resampling.NEAREST).quantize(colors=128).save(HERE/name,optimize=True)
screen("Board");text(16,129,"Board",23,bold=True);text(277,137,"Saved views",14,BLUE)
filter(166,"All projects");filter(218,"Labels: 2 selected")
text(20,274,"Match any: Feature, Improvement",14,BLUE)
filter(303,"In Progress");text(17,364,"In Progress",18,bold=True)
card(399,"ENG-102","Add example import validation","Project Atlas · Working","Feature")
card(530,"ENG-106","Improve fictional report filters","Project Horizon · In Progress","Improvement")
save("board-v0125.png")
screen("Agents");text(16,129,"Agents (3)",23,bold=True)
filter(166,"Workspace: All");filter(220,"Group by: Workspace")
text(18,281,"Project Atlas (2)",18,bold=True)
card(310,"ENG-102","Coordinator","Codex · Working","View terminal preview")
card(442,"ENG-104","Product Engineer","Codex · Done","View terminal preview")
text(18,587,"Project Horizon (1)",18,bold=True)
card(619,"ENG-106","Reviewer","Claude Code · Needs you","Review actual request")
save("agents-v0125.png")
