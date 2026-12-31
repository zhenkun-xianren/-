package com.sr71.radar

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.inputmethod.InputMethodManager
import android.widget.*

internal object DistanceStore {
    private const val NAME = "radar_distance"
    private const val PAIR = "limits_dm"
    fun read(c: Context): DistanceLimits = try {
        DistanceLimits.unpack(c.getSharedPreferences(NAME,0).getInt(PAIR,DistanceLimits().packed))
    } catch (_: ClassCastException) { DistanceLimits() }

    fun save(c: Context, value: DistanceLimits) {
        c.getSharedPreferences(NAME,0).edit().putInt(PAIR,value.packed).apply()
    }
}

internal class DistanceEditor(
    c: Context,
    private val preview: (DistanceLimits) -> Unit,
    private val finish: (DistanceLimits?) -> Unit
) : ScrollView(c) {
    private val body = LinearLayout(c)
    private var changing = false
    private var draft: DistanceLimits? = null
    private val note = label("",14,0xFFAAC3D6.toInt())
    private val applyButton = button("保存并应用", "distance-save")
    private val x: Field
    private val y: Field

    private fun plate(bg: Int, edge: Int) = GradientDrawable().apply {
        setColor(bg); setStroke(1,edge); cornerRadius = 12f
    }
    private fun label(value:String, size:Int, color:Int) = TextView(context).apply {
        text=value; setTextSize(TypedValue.COMPLEX_UNIT_PX,size.toFloat())
        setTextColor(color); gravity=Gravity.CENTER_VERTICAL
    }
    private fun row() = LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
    private fun button(value:String, key:String) = Button(context).apply {
        text=value; tag=key; isAllCaps=false
        setTextSize(TypedValue.COMPLEX_UNIT_PX,if (value.length == 1) 25f else 18f)
        setTextColor(HudStyle.TXT); typeface=Typeface.DEFAULT_BOLD
        background=plate(0xFF162F44.toInt(),0xFF375269.toInt())
        minWidth=0; minHeight=0; setPadding(0,0,0,0)
    }
    private fun lp(w:Int,h:Int,weight:Float=0f) = LinearLayout.LayoutParams(w,h,weight)

    private inner class Field(val brake:Boolean) {
        val key=if(brake) "brake" else "warning"
        val title=if(brake) "制动距离" else "警告距离"
        val tint=if(brake) RadarBands.RED else RadarBands.YELLOW
        val input=EditText(context)
        val span=label("",17,HudStyle.TXT)
        val slider=SeekBar(context)
        val minus=button("−",key+"-minus")
        val plus=button("+",key+"-plus")
        init {
            val box=LinearLayout(context).apply {
                orientation=LinearLayout.VERTICAL; setPadding(12,7,12,5)
                background=plate(0xFF0E2031.toInt(),tint)
            }
            val top=row()
            top.addView(label(title,19,tint).apply{typeface=Typeface.DEFAULT_BOLD},lp(0,30,1f))
            top.addView(label(if(brake) "闪红 · 语音报警 · 制动" else "闪黄 · 语音报警 · 不制动",15,HudStyle.TXT))
            box.addView(top)
            val edit=row()
            edit.addView(span,lp(0,50,1f))
            minus.contentDescription="减小"+title
            plus.contentDescription="增大"+title
            edit.addView(minus,lp(55,48))
            input.apply {
                tag=key+"-input"; contentDescription=title+"（米）"
                setSingleLine(); isSaveEnabled=false
                inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setTextSize(TypedValue.COMPLEX_UNIT_PX,24f); typeface=Typeface.DEFAULT_BOLD
                setTextColor(tint); setPadding(0,0,0,0); gravity=Gravity.CENTER
                background=plate(0xFF041321.toInt(),0xFF395269.toInt())
                setSelectAllOnFocus(true)
                addTextChangedListener(object:android.text.TextWatcher {
                    override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                    override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
                    override fun afterTextChanged(s:android.text.Editable?) { if(!changing) validateDraft() }
                })
            }
            edit.addView(input,lp(90,48).apply{leftMargin=5})
            edit.addView(label("米",16,HudStyle.TXT).apply{gravity=Gravity.CENTER},lp(34,48))
            edit.addView(plus,lp(55,48))
            box.addView(edit)
            slider.tag=key+"-slider"; slider.max=199; slider.isSaveEnabled=false
            slider.contentDescription=title;slider.progressTintList=android.content.res.ColorStateList.valueOf(tint)
            slider.thumbTintList=slider.progressTintList
            slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(v:SeekBar, p:Int, fromUser:Boolean){
                    if(fromUser && !changing) update(p+1)
                }
                override fun onStartTrackingTouch(v:SeekBar) {}
                override fun onStopTrackingTouch(v:SeekBar) {}
            })
            minus.setOnClickListener { update(slider.progress) }
            plus.setOnClickListener { update(slider.progress+2) }
            box.addView(slider,lp(MATCH_PARENT,44))
            body.addView(box,lp(MATCH_PARENT,144).apply{topMargin=9})
        }
        fun parsed():Int? {
            val v=input.text.toString().replace(',','.')
            if(!v.matches(Regex("[0-9]{1,2}([.][0-9]?)?")))return null
            return v.substringBefore('.').toInt()*10 + (v.substringAfter('.',"").toIntOrNull() ?: 0)
        }
        fun update(value:Int) {
            val next=if(brake) value.coerceIn(1,(y.parsed() ?: 200).coerceIn(2,200)-1)
                else value.coerceIn((x.parsed() ?: 1).coerceIn(1,199)+1,200)
            input.setText(DistanceLimits.metres(next))
            slider.progress=next-1
        }
    }
    init {
        isFillViewport=true; isClickable=true
        background=plate(0xFF0A1928.toInt(),0xFF29445B.toInt())
        body.orientation=LinearLayout.VERTICAL; body.setPadding(14,10,14,12)
        addView(body,LayoutParams(MATCH_PARENT,LayoutParams.WRAP_CONTENT))
        val top=row()
        top.addView(label("检测距离设置",20,HudStyle.TXT).apply{typeface=Typeface.DEFAULT_BOLD},lp(0,36,1f))
        top.addView(label("四路雷达共用",15,HudStyle.ACCENT))
        body.addView(top)
        x=Field(true); y=Field(false)
        body.addView(note,lp(MATCH_PARENT,44,1f))
        val actions=row()
        actions.addView(button("取消","distance-cancel").apply {setOnClickListener{cancel()}},lp(0,51,1f))
        applyButton.background=plate(HudStyle.ACCENT,HudStyle.ACCENT)
        applyButton.setTextColor(HudStyle.BG)
        applyButton.setOnClickListener {
            val next=draft ?: return@setOnClickListener
            DistanceStore.save(context,next)
            hide();finish(next)
        }
        actions.addView(applyButton,lp(0,51,1.45f).apply{leftMargin=10})
        body.addView(actions,lp(MATCH_PARENT,51))
        visibility=View.GONE
    }
    private fun validateDraft(){
        val a=x.parsed() ?: -1
        val b=y.parsed() ?: -1
        val valid=DistanceLimits.valid(a,b)
        applyButton.isEnabled=valid;applyButton.alpha=if(valid) 1f else .38f
        if(!valid){
            draft=null
            note.setTextColor(RadarBands.RED)
            note.text=if(a in 1..200 && b in 1..200) "制动距离必须小于警告距离" else "请输入 0.1～20.0 米，最多一位小数"
            return
        }
        val value=DistanceLimits(a,b)
        draft=value
        x.slider.progress=a-1;y.slider.progress=b-1
        val red=DistanceLimits.metres(a);val yellow=DistanceLimits.metres(b)
        x.span.text="0 – "+red+" 米"
        y.span.text=red+" – "+yellow+" 米"
        note.setTextColor(0xFFB6CCDE.toInt())
        note.text="预览中，保存后生效。超过 "+yellow+" 米无雷达报警"
        preview(value)
    }
    fun open(value:DistanceLimits){
        changing=true
        x.input.setText(DistanceLimits.metres(value.brake));y.input.setText(DistanceLimits.metres(value.warning))
        changing=false
        visibility=View.VISIBLE;scrollTo(0,0);validateDraft()
    }
    private fun hide(){
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(windowToken,0)
        clearFocus();visibility=View.GONE
    }
    fun cancel(){hide();finish(null)}
}
