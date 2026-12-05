package io.tethermax.app;
public final class WorkspaceRoutesTest {
 private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
 public static void main(String[] args){
  WorkspaceRoutes routes=new WorkspaceRoutes(0);
  routes.go(2);routes.go(5);require(routes.back()==2,"Settings must return to Analysis");
  routes.go(5);WorkspaceRoutes rotated=new WorkspaceRoutes(routes.current(),routes.saveHistory());require(rotated.back()==2,"Rotation must preserve the source workspace");routes.back();
  routes.go(4);routes.go(1);routes.go(6);require(routes.back()==1&&routes.back()==4,"Detail drill-down must unwind in order");
  routes.go(6);routes.go(3);require(routes.back()==0,"A primary tab must not retain another tab's detail history");
  require(routes.back()==-1,"Back at the home root must leave the Activity");
  require(new WorkspaceRoutes(6).back()==4,"Restored health must return to Devices");
  require(new WorkspaceRoutes(5).back()==0,"Restored settings must have a valid exit");
  require(new WorkspaceRoutes(99).current()==0,"Unknown saved routes must recover safely");
  routes.go(2);routes.go(99);require(routes.current()==2,"Invalid navigation must not corrupt current state");
  for(int i=0;i<100;i++){routes.go(1);routes.go(5);routes.go(6);}for(int i=0;i<17;i++)routes.back();require(routes.current()==0,"Detail history must be bounded and return home");
  require(WorkspaceRoutes.group(1)==4&&WorkspaceRoutes.group(6)==4&&WorkspaceRoutes.group(5)==-1,"Details must keep their parent tab while settings remain separate");
  System.out.println("PASS navigation: primary tabs, source-aware back, nested details, restored state, invalid routes, bounded history");
 }
}
