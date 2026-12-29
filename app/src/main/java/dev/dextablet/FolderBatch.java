package dev.dextablet;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import dev.dextablet.core.*;
import java.io.*;
import java.util.*;

/** Parent before children. Keep exact provider URIs rather than reconstructing filesystem paths. */
final class FolderBatch {
    static final class Item {
        final String relative,remote;
        final Uri uri;
        final boolean directory;
        final long size;
        Item(String path,String remote,Uri uri,boolean directory,long size){
            this.size=directory?-1:size;
            this.relative=FolderPath.check(path);this.remote=remote;this.uri=uri;this.directory=directory;
        }
    }
    final List<Item> items=new ArrayList<>();
    private final FolderPath paths=new FolderPath();
    private final Set<String> seen=new HashSet<>();
    private final Map<String,Uri> created=new HashMap<>();
    final String destination="/sdcard/Download/DeXTablet/"+UUID.randomUUID();
    private final TransferPlan scanning;
    FolderBatch(TransferPlan scanning){this.scanning=scanning;}
    private void check()throws IOException{
        if(scanning.cancelled())throw new InterruptedIOException("폴더 검색 취소");
    }
    static Uri root(Uri tree){
        return DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree));
    }
    void upload(ContentResolver resolver,Uri tree)throws IOException{
        String name;
        try(Cursor c=resolver.query(root(tree),new String[]{Document.COLUMN_DISPLAY_NAME},null,null,null)){
            if(c==null||!c.moveToFirst())throw new IOException("선택한 폴더를 열 수 없습니다");
            name=c.getString(0);
        }
        String path=paths.child("",name);
        items.add(new Item(path,null,root(tree),true,-1));
        scanLocal(resolver,tree,DocumentsContract.getTreeDocumentId(tree),path);
    }
    private void scanLocal(ContentResolver resolver,Uri tree,String id,String parent)throws IOException{
        check();
        if(!seen.add(id))throw new IOException("중복 폴더 참조를 발견했습니다");
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id);
        List<Item> dirs=new ArrayList<>();
        String[] columns={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE};
        try(Cursor c=resolver.query(children,columns,null,null,null)){
            if(c==null)throw new IOException("하위 폴더를 읽을 수 없습니다");
            while(c.moveToNext()){
                check();
                Uri child=DocumentsContract.buildDocumentUriUsingTree(tree,c.getString(0));
                Item item=new Item(paths.child(parent,c.getString(1)),null,child,Document.MIME_TYPE_DIR.equals(c.getString(2)),
                        c.getColumnCount()>3&&!c.isNull(3)?c.getLong(3):-1);
                items.add(item);if(item.directory)dirs.add(item);
            }
        }
        for(Item d:dirs)scanLocal(resolver,tree,DocumentsContract.getDocumentId(d.uri),d.relative);
    }
    void download(AdbSync sync,String directory,Uri tree)throws IOException{
        created.put("",root(tree));
        String path=paths.child("",FolderPath.leaf(FolderPath.remote(directory)));
        items.add(new Item(path,directory,null,true,-1));
        scanRemote(sync,directory,path);
    }
    private void scanRemote(AdbSync sync,String directory,String parent)throws IOException{
        check();
        for(AdbSync.Entry entry:sync.list(directory)){
            check();
            if(!entry.directory&&!entry.regular)continue;
            String relative=paths.child(parent,entry.name),remote=FolderPath.remote(directory+"/"+entry.name);
            items.add(new Item(relative,remote,null,entry.directory,entry.size));
            if(entry.directory)scanRemote(sync,remote,relative);
        }
    }
    Uri create(ContentResolver resolver,Item item)throws IOException{
        Uri parent=created.get(FolderPath.parent(item.relative));
        if(parent==null)throw new IOException("상위 폴더를 만들 수 없습니다");
        Uri doc=DocumentsContract.createDocument(resolver,parent,item.directory?Document.MIME_TYPE_DIR:"application/octet-stream",
                FolderPath.leaf(item.relative));
        if(doc==null)throw new IOException("파일이나 폴더를 만들 수 없습니다");
        if(item.directory)created.put(item.relative,doc);
        return doc;
    }
}
