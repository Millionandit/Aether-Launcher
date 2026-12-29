import os
root=r"C:\ProjectAether"
p=os.path.join(root,'virtual-core','src','main','AndroidManifest.xml')
s=open(p,'r',encoding='utf-8').read()
old='''        <!-- Proxy receiver -->
        <receiver android:name="com.aether.virtualcore.StubReceiver" android:exported="false" />'''
new='''        <!-- Proxy receiver -->
        <receiver android:name="com.aether.virtualcore.StubReceiver" android:exported="false" />
        <receiver android:name="com.aether.virtualcore.SplitInstallerReceiver" android:exported="false" />'''
if old in s:
    open(p,'w',encoding='utf-8').write(s.replace(old,new))
    print('ok')
else:
    print('NOT FOUND')
