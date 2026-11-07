package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.DiffStatus;
import com.pd.diskcatalog.model.FolderNode;

import javax.swing.event.EventListenerList;
import javax.swing.event.TreeModelEvent;
import javax.swing.event.TreeModelListener;
import javax.swing.tree.TreeModel;
import javax.swing.tree.TreePath;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The folders of a catalog as a {@link TreeModel}, showing only the folders that have files of the
 * shown statuses (every folder when shown is null). Child lists are built when a folder is first
 * expanded and kept until the filter changes.
 */
final class FolderTreeModel implements TreeModel {

    private final EventListenerList listeners = new EventListenerList();
    private final Map<FolderNode, List<FolderNode>> children = new IdentityHashMap<>();
    private FolderNode root;
    private Set<DiffStatus> shown;

    void setRoot(FolderNode root, Set<DiffStatus> shown) {
        this.root = root;
        this.shown = shown == null ? null : Set.copyOf(shown);
        children.clear();
        fireStructureChanged();
    }

    /** Changes the shown statuses; the tree is rebuilt, so expansion must be restored by the caller. */
    void setShown(Set<DiffStatus> shown) {
        this.shown = shown == null ? null : Set.copyOf(shown);
        children.clear();
        fireStructureChanged();
    }

    Set<DiffStatus> shown() {
        return shown;
    }

    /** Whether node is in the tree for the current filter (its ancestors are visible too). */
    boolean isShown(FolderNode node) {
        return node.isRoot() || node.isVisible(shown);
    }

    static TreePath pathOf(FolderNode node) {
        return new TreePath(node.pathFromRoot().toArray());
    }

    private List<FolderNode> childrenOf(Object parent) {
        return children.computeIfAbsent((FolderNode) parent, p -> p.visibleFolders(shown));
    }

    @Override
    public Object getRoot() {
        return root;
    }

    @Override
    public Object getChild(Object parent, int index) {
        return childrenOf(parent).get(index);
    }

    @Override
    public int getChildCount(Object parent) {
        return childrenOf(parent).size();
    }

    @Override
    public boolean isLeaf(Object node) {
        return getChildCount(node) == 0;
    }

    @Override
    public void valueForPathChanged(TreePath path, Object newValue) {
        // not editable
    }

    @Override
    public int getIndexOfChild(Object parent, Object child) {
        if (parent == null || child == null) return -1;
        return childrenOf(parent).indexOf(child);
    }

    @Override
    public void addTreeModelListener(TreeModelListener l) {
        listeners.add(TreeModelListener.class, l);
    }

    @Override
    public void removeTreeModelListener(TreeModelListener l) {
        listeners.remove(TreeModelListener.class, l);
    }

    private void fireStructureChanged() {
        TreeModelEvent e = new TreeModelEvent(this, root == null ? (Object[]) null : new Object[]{root});
        for (TreeModelListener l : listeners.getListeners(TreeModelListener.class)) l.treeStructureChanged(e);
    }
}
