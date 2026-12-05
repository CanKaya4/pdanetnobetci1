package io.tethermax.app;
import java.util.ArrayDeque;

/** Navigation state only. Stable IDs also keep saved Activity state compatible. */
final class WorkspaceRoutes {
 static final int[] PRIMARY={0,3,4,2};
 private final ArrayDeque<Integer> history=new ArrayDeque<>();
 private int current;
 WorkspaceRoutes(int restored){this(restored,null);}
 WorkspaceRoutes(int restored,int[] savedHistory){current=valid(restored)?restored:0;if(savedHistory!=null){for(int page:savedHistory){if(history.size()>=16)break;if(valid(page))history.addLast(page);}}else if(current==1||current==6)history.push(4);else if(current==5)history.push(0);}
 int[] saveHistory(){int[] saved=new int[history.size()];int i=0;for(int page:history)saved[i++]=page;return saved;}
 static boolean valid(int page){return page>=0&&page<=6;}
 static int group(int page){return page==1||page==6?4:page==5?-1:page;}
 int current(){return current;}
 int go(int page){
  if(!valid(page)||page==current)return current;
  boolean primary=false;for(int route:PRIMARY)if(route==page)primary=true;
  if(primary)history.clear();else{if(history.size()>=16)history.removeLast();history.push(current);}
  current=page;return current;
 }
 int back(){if(!history.isEmpty())current=history.pop();else if(current!=0)current=0;else return -1;return current;}
 static String title(int page){return new String[]{"Bağlantı","Eşleştirme","Analiz","Performans","Cihazlar","Ayarlar","Telefon sağlığı"}[page];}
 static String subtitle(int page){return new String[]{"Mobil internetin. Kendi kontrolünde.","Yalnızca güvendiğin bilgisayarlarla.","Bağlantının davranışını daha iyi anla.","Her kullanım için doğru denge.","Telefonun ve güvenilen bilgisayarların.","TetherMax, senin tercihlerine göre.","Telefonunun durumunu yakından izle."}[page];}
}
