import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.util.*;
import static java.lang.Math.*;

final class DownloadsPage extends JPanel {
    private final MCLG app;
    private final DownloadQueue queue;
    private final JLabel summary=MCLG.hint(" ");
    private final Rows rows=new Rows();
    private final JPanel empty=MCLG.panel(new GridBagLayout());
    private final JPanel cards=MCLG.panel(new CardLayout());
    private final HashMap<DownloadQueue.Job,Row> items=new HashMap<>();
    private static class Rows extends JPanel implements Scrollable {
        Rows(){setOpaque(false);setLayout(new BoxLayout(this,BoxLayout.Y_AXIS));}
        public boolean getScrollableTracksViewportWidth(){return true;}
        public boolean getScrollableTracksViewportHeight(){return false;}
        public Dimension getPreferredScrollableViewportSize(){return new Dimension(480,360);}
        public int getScrollableUnitIncrement(Rectangle r,int o,int d){return 22;}
        public int getScrollableBlockIncrement(Rectangle r,int o,int d){return max(22,r.height-40);}
    }
    DownloadsPage(MCLG app,DownloadQueue queue){
        super(new BorderLayout(0,16));this.app=app;this.queue=queue;setOpaque(false);
        var header=MCLG.panel(new BorderLayout());
        header.add(MCLG.title("下载管理"),BorderLayout.WEST);
        header.add(MCLG.row(MCLG.button("清除已结束",()->{queue.clearFinished();refresh();}),
            MCLG.primary("添加下载",()->app.show(1))),BorderLayout.EAST);
        header.add(summary,BorderLayout.SOUTH);add(header,BorderLayout.NORTH);
        var scroll=new JScrollPane(rows,ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(null);scroll.getViewport().setBackground(Style.white);
        var icon=new JLabel(new ImageIcon(Landscape.logo().getScaledInstance(68,68,Image.SCALE_SMOOTH)));
        var title=MCLG.label("还没有下载任务",18,Style.ink);title.setHorizontalAlignment(SwingConstants.CENTER);
        var hint=MCLG.hint("从下载中心添加游戏或资源，就可以在这里查看进度。");
        empty.add(MCLG.stack(icon,title,hint));
        cards.add(empty,"empty");cards.add(scroll,"tasks");add(cards);
        add(MCLG.hint("最多同时下载 3 个任务。重启后自动恢复未完成的下载，手动暂停的任务保持暂停。"),BorderLayout.SOUTH);
    }
    void refresh(){
        var jobs=queue.list();
        int running=0,waiting=0,paused=0;double speed=0;
        if(items.size()!=jobs.size()||!items.keySet().containsAll(jobs)){
            items.clear();rows.removeAll();
            for(var job:jobs){
                var row=new Row(job);items.put(job,row);rows.add(row);rows.add(Box.createVerticalStrut(10));
            }
            ((CardLayout)cards.getLayout()).show(cards,jobs.isEmpty()?"empty":"tasks");
            rows.revalidate();rows.repaint();
        }
        for(var j:jobs){
            switch(j.state){
                case INSTALLING,RUNNING->{running++;speed+=j.speed;}
                case WAITING->waiting++;
                case PAUSED->paused++;
                default->{}
            }
            items.get(j).update();
        }
        summary.setText("全部 "+jobs.size()+"     进行中 "+running+"     排队 "+waiting+"     暂停 "+paused+"       ·       总速度 "+DownloadProgress.format((long)speed)+"/s");
    }
    final class Row extends JPanel {
        final DownloadQueue.Job job;
        final JLabel name=MCLG.label("",15,Style.ink),state=MCLG.hint(""),detail=MCLG.hint(""),stats=MCLG.hint("");
        final JPanel actions=MCLG.panel(new FlowLayout(FlowLayout.RIGHT,6,0));
        final JProgressBar bar=new JProgressBar(0,100);
        DownloadQueue.State shown;
        Row(DownloadQueue.Job job){
            super(new BorderLayout());this.job=job;setOpaque(false);
            setMaximumSize(new Dimension(Integer.MAX_VALUE,128));setPreferredSize(new Dimension(400,128));
            var body=Style.card(Style.bg,13);var top=MCLG.panel(new BorderLayout(8,0));
            name.setFont(name.getFont().deriveFont(Font.BOLD));top.add(name);top.add(state,BorderLayout.EAST);
            body.add(top,BorderLayout.NORTH);
            var middle=MCLG.panel(new BorderLayout(0,4));middle.setBorder(new EmptyBorder(4,0,8,0));
            middle.add(detail,BorderLayout.NORTH);bar.setPreferredSize(new Dimension(100,9));middle.add(bar,BorderLayout.SOUTH);
            body.add(middle);
            var bottom=MCLG.panel(new BorderLayout());bottom.add(stats);bottom.add(actions,BorderLayout.EAST);
            body.add(bottom,BorderLayout.SOUTH);add(body);
        }
        void action(String text,Runnable fn,boolean primary){
            JButton b=primary?MCLG.primary(text,fn):MCLG.button(text,fn);
            b.setBorder(new EmptyBorder(6,13,6,13));actions.add(b);
        }
        void update(){
            var current=job.state;
            if(shown!=current){
                shown=current;actions.removeAll();
                switch(current){
                    case RUNNING,WAITING->action("暂停",()->{queue.pause(job);refresh();},false);
                    case PAUSED,FAILED->action(current==DownloadQueue.State.PAUSED?"继续":"重试",()->{queue.resume(job);refresh();},true);
                    case CONFIRM->action("确认安装",()->app.confirmPlan(job),true);
                    default->{}
                }
                if(!current.finished()&&current!=DownloadQueue.State.INSTALLING)action("取消",()->{queue.cancel(job);refresh();},false);
                if(actions.getComponentCount()==0)actions.add(Box.createVerticalStrut(30));
                actions.revalidate();actions.repaint();
            }
            var r=job.request;
            name.setText(r.name());name.setToolTipText(r.name());
            var note=job.note==null?"":job.note;
            String target=r.kind()==DownloadQueue.Kind.LAUNCHER?"启动器更新":r.instance().isEmpty()?"整合包清单":r.instance();
            detail.setText(target+(note.isBlank()?"":"    ·    "+note));detail.setToolTipText(detail.getText());
            state.setText(current.label+"   "+job.progress());
            state.setForeground(current==DownloadQueue.State.FAILED?new Color(0xb43930):current==DownloadQueue.State.DONE?new Color(0x00784f):Style.green);
            bar.setIndeterminate(current==DownloadQueue.State.RUNNING&&job.total<=0);
            bar.setValue(current==DownloadQueue.State.DONE||current==DownloadQueue.State.CONFIRM?100:
                job.total<=0?0:min(99,(int)(100.0*job.done/job.total)));
            String speed=DownloadProgress.format((long)job.speed)+"/s";
            stats.setText(job.size()+(current==DownloadQueue.State.RUNNING?"     ·     "+speed+"     ·     剩余 "+job.eta():""));
            stats.setToolTipText(stats.getText());
        }
    }
}
