package com.example.goodspuzzleautomatcher

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class VisionCandidate(val region: ScreenRegion, val descriptor: FloatArray, val confidence: Float)
data class CandidateGroup(val members: List<Int>, val similarity: Float)

/**
 * Experimental color/chroma segmentation and appearance grouping.
 * Diagnostic proposals only; not a trained AI model and never drives gestures.
 */
object ProductRecognition {
    fun detectCandidates(bitmap: Bitmap): List<VisionCandidate> {
        val sw = 180
        val sh = 400
        val small = Bitmap.createScaledBitmap(bitmap, sw, sh, true)
        val mask = BooleanArray(sw * sh)
        val hsv = FloatArray(3)
        for (y in 42 until 320) for (x in 5 until 175) {
            Color.colorToHSV(small.getPixel(x, y), hsv)
            mask[y * sw + x] = (hsv[1] > 0.34f && hsv[2] > 0.20f) ||
                (hsv[1] > 0.18f && hsv[2] > 0.76f)
        }
        val seen = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        val found = mutableListOf<VisionCandidate>()
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var head = 0; var tail = 0
            queue[tail++] = start; seen[start] = true
            var minX = sw; var minY = sh; var maxX = 0; var maxY = 0; var area = 0
            while (head < tail) {
                val index = queue[head++]
                val x = index % sw; val y = index / sw
                minX = min(minX, x); maxX = max(maxX, x)
                minY = min(minY, y); maxY = max(maxY, y); area++
                if (x > 0) { val n=index-1; if(mask[n]&&!seen[n]){seen[n]=true;queue[tail++]=n} }
                if (x+1 < sw) { val n=index+1; if(mask[n]&&!seen[n]){seen[n]=true;queue[tail++]=n} }
                if (y > 0) { val n=index-sw; if(mask[n]&&!seen[n]){seen[n]=true;queue[tail++]=n} }
                if (y+1 < sh) { val n=index+sw; if(mask[n]&&!seen[n]){seen[n]=true;queue[tail++]=n} }
            }
            val bw=maxX-minX+1; val bh=maxY-minY+1
            val ratio=bw.toFloat()/bh.coerceAtLeast(1)
            if(area<90||bw<5||bh<9||bw>65||bh>105||ratio<0.22f||ratio>1.65f||area.toFloat()/(bw*bh)<0.10f) continue
            val crop=Bitmap.createBitmap(small,minX,minY,bw,bh)
            val descriptor=describe(crop); crop.recycle()
            val sx=bitmap.width/sw.toFloat(); val sy=bitmap.height/sh.toFloat()
            val box=ScreenRegion((minX*sx).toInt(),(minY*sy).toInt(),((maxX+1)*sx).toInt(),((maxY+1)*sy).toInt())
            val fill=area.toFloat()/(bw*bh)
            val confidence=(0.45f+min(0.35f,fill*0.35f)+min(0.20f,area/2500f*0.20f)).coerceIn(0f,0.99f)
            found += VisionCandidate(box,descriptor,confidence)
        }
        small.recycle()
        return found.sortedByDescending { (it.region.bottom-it.region.top)*(it.region.right-it.region.left) }.take(70)
    }

    fun groupSimilar(candidates: List<VisionCandidate>): List<CandidateGroup> {
        val used=BooleanArray(candidates.size); val groups=mutableListOf<CandidateGroup>()
        for(i in candidates.indices) {
            if(used[i]) continue
            val members=mutableListOf(i); used[i]=true
            for(j in i+1 until candidates.size) {
                if(!used[j]&&distance(candidates[i].descriptor,candidates[j].descriptor)<0.20f){members+=j;used[j]=true}
            }
            if(members.size>=2) groups+=CandidateGroup(members,1f-members.drop(1).map{distance(candidates[i].descriptor,candidates[it].descriptor)}.average().toFloat())
        }
        return groups
    }

    private fun describe(bitmap: Bitmap): FloatArray {
        val hist=FloatArray(18); val hsv=FloatArray(3); val grid=FloatArray(12)
        for(gy in 0..2) for(gx in 0..1) {
            val x0=gx*bitmap.width/2; val x1=max(x0+1,(gx+1)*bitmap.width/2)
            val y0=gy*bitmap.height/3; val y1=max(y0+1,(gy+1)*bitmap.height/3)
            var r=0.0; var g=0.0; var n=0
            for(y in y0 until min(y1,bitmap.height)) for(x in x0 until min(x1,bitmap.width)) {
                val c=bitmap.getPixel(x,y); Color.colorToHSV(c,hsv)
                val hb=(hsv[0]/360f*6).toInt().coerceIn(0,5)
                hist[hb*3+(hsv[1]*3).toInt().coerceIn(0,2)]++
                r+=Color.red(c); g+=Color.green(c); n++
            }
            val k=(gy*2+gx)*2
            if(n>0){grid[k]=(r/n/255.0).toFloat();grid[k+1]=(g/n/255.0).toFloat()}
        }
        val sum=hist.sum().coerceAtLeast(1f)
        for(i in hist.indices) hist[i]/=sum
        return hist+grid+floatArrayOf(bitmap.width.toFloat()/bitmap.height.coerceAtLeast(1))
    }

    private fun distance(a:FloatArray,b:FloatArray):Float {
        var d=0f
        for(i in 0 until min(a.size,b.size)) d+=abs(a[i]-b[i])
        return d/max(1,min(a.size,b.size))
    }
}
