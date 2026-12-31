package space.linuxct.nothing.icongen;

interface IPrivilegedInventoryService {
    String queryLauncherComponents(int userId) = 1;
    String queryPackageApkPaths(int userId, in String[] packageNames) = 2;
    void destroy() = 16777114;
}
