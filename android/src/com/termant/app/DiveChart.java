package com.termant.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import com.termant.app.dive.DiveData;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Lightweight charts; values are not medical or safety guidance. */
final class DiveChart extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Double> xs = new ArrayList<>(), ys = new ArrayList<>();
    private final boolean bars, inverted;
    private double xmin, xmax, ymin, ymax;
    private DiveChart(Context c, boolean bars, boolean inverted, String description) {
        super(c); this.bars = bars; this.inverted = inverted; setContentDescription(description);
    }
    static DiveChart profile(Context c, DiveData d) {
        DiveChart chart = new DiveChart(c, false, true, "Depth profile for " + d.start + ", " + d.samples.size() + " samples");
        List<DiveData.Sample> samples = new ArrayList<>(d.samples);
        Collections.sort(samples, Comparator.comparingDouble(s -> s.time));
        for (DiveData.Sample s : samples) { chart.xs.add(s.time); chart.ys.add(s.depth); }
        chart.bounds(true); return chart;
    }
    static DiveChart trend(Context c, List<DiveData> dives) {
        DiveChart chart = new DiveChart(c, false, false, "Maximum depth by dive, sorted by recorded start time");
        for (int i=0; i<dives.size(); i++) { chart.xs.add((double)i + 1); chart.ys.add(dives.get(i).maxDepth); }
        chart.bounds(true); return chart;
    }
    static DiveChart histogram(Context c, List<DiveData> dives, int type) {
        DiveChart chart = new DiveChart(c, true, false, type == 0 ? "Histogram of dive durations" : type == 1 ? "Histogram of maximum depths" : "Histogram of sample temperatures");
        List<Double> values = new ArrayList<>();
        for (DiveData d : dives) {
            if (type == 0) values.add(d.duration);
            else if (type == 1) values.add(d.maxDepth);
            else for (DiveData.Sample s : d.samples) if (Double.isFinite(s.temperature)) values.add(s.temperature);
        }
        if (values.isEmpty()) return chart;
        double min = Collections.min(values), max = Collections.max(values);
        if (min == max) { min -= 0.5; max += 0.5; }
        int count = Math.min(10, Math.max(1, (int)Math.ceil(Math.sqrt(values.size()))));
        int[] bins = new int[count];
        for (double value : values) {
            int bin = (int)((value - min) / (max - min) * count);
            bins[Math.max(0, Math.min(count - 1, bin))]++;
        }
        for (int bin : bins) chart.ys.add((double)bin);
        chart.xmin = min; chart.xmax = max; chart.ymin = 0;
        chart.ymax = Math.max(1, Collections.max(chart.ys));
        return chart;
    }
    private void bounds(boolean includeZero) {
        if (xs.isEmpty()) return;
        xmin = Collections.min(xs); xmax = Collections.max(xs);
        ymin = Collections.min(ys); ymax = Collections.max(ys);
        if (includeZero) ymin = Math.min(0, ymin);
        if (xmin == xmax) xmax = xmin + 1;
        if (ymin == ymax) ymax = ymin + 1;
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float left = 55*density, right = getWidth()-16*density, top = 18*density, bottom = getHeight()-30*density;
        if (right <= left || bottom <= top) return;
        paint.setTextSize(10*density); paint.setStrokeWidth(density); paint.setColor(Theme.muted()); paint.setStyle(Paint.Style.FILL);
        if (ys.isEmpty()) { canvas.drawText("No usable samples", left, (top+bottom)/2, paint); return; }
        canvas.drawLine(left, top, left, bottom, paint); canvas.drawLine(left, bottom, right, bottom, paint);
        canvas.drawText(format(inverted ? ymin : ymax), 4*density, top+5*density, paint);
        canvas.drawText(format(inverted ? ymax : ymin), 4*density, bottom, paint);
        canvas.drawText(format(xmin), left, bottom+18*density, paint);
        String end = format(xmax); canvas.drawText(end, right-paint.measureText(end), bottom+18*density, paint);
        paint.setColor(Theme.accent());
        if (bars) {
            float width = (right-left)/ys.size();
            for (int i=0; i<ys.size(); i++) {
                float y = bottom - (float)(ys.get(i)/ymax)*(bottom-top);
                canvas.drawRect(left+i*width+2*density, y, left+(i+1)*width-2*density, bottom, paint);
            }
        } else {
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(2*density);
            Path path = new Path();
            for (int i=0; i<xs.size(); i++) {
                float x = left + (float)((xs.get(i)-xmin)/(xmax-xmin))*(right-left);
                double fraction = (ys.get(i)-ymin)/(ymax-ymin);
                float y = inverted ? top+(float)fraction*(bottom-top) : bottom-(float)fraction*(bottom-top);
                if (i == 0) path.moveTo(x,y); else path.lineTo(x,y);
                if (xs.size() == 1) { paint.setStyle(Paint.Style.FILL); canvas.drawCircle(x, y, 3*density, paint); paint.setStyle(Paint.Style.STROKE); }
            }
            canvas.drawPath(path, paint); paint.setStyle(Paint.Style.FILL);
        }
    }
    private static String format(double n) { return String.format(Locale.getDefault(), Math.abs(n) >= 100 ? "%.0f" : "%.1f", n); }
}
