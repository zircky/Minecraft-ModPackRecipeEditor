package dev.recipeeditor.ui;

import dev.recipeeditor.registry.RegistryEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;

/** ListView virtualizes rows. Registry entries remain data until a visible cell needs them. */
final class IngredientGrid extends ListView<Integer> {
    private final Function<RegistryEntry,Button> createTile;
    private final Consumer<RegistryEntry> select;
    private List<RegistryEntry> entries=List.of();
    private int columns=10;
    private int active=-1;
    private boolean named;

    IngredientGrid(final Function<RegistryEntry,Button> createTile,final Consumer<RegistryEntry> select) {
        this.createTile=createTile;
        this.select=select;
        setId("ingredient-grid");
        setAccessibleText("Resource catalog");
        getStyleClass().add("ingredient-grid");
        setFixedCellSize(51);
        setPrefHeight(310);
        setCellFactory(view->new Row());
        widthProperty().addListener((value,before,after)->updateColumns());
        addEventFilter(KeyEvent.KEY_PRESSED,this::move);
    }

    void entries(final List<RegistryEntry> values,final String selected) {
        entries=values;
        active=-1;
        for(int index=0;index<entries.size();index++) {
            if(entries.get(index).id().toString().equals(selected)){active=index;break;}
        }
        rebuildRows();
        scrollTo(active<0?0:active/columns);
    }

    void named(final boolean value) {
        if(named==value)return;
        named=value;
        setFixedCellSize(named?68:51);
        updateColumns();
        refresh();
    }

    int tileWidth() { return named?66:46; }
    boolean selectedInResults(final String id) {
        return active>=0&&active<entries.size()&&entries.get(active).id().toString().equals(id);
    }

    private void updateColumns() {
        final int next=Math.max(1,(int)(getWidth()-24)/(tileWidth()+4));
        if(getWidth()<=0||next==columns)return;
        columns=next;
        rebuildRows();
        if(active>=0)scrollTo(active/columns);
    }

    private void rebuildRows() {
        final int rowCount=(entries.size()+columns-1)/columns;
        if(getItems().size()==rowCount){refresh();return;}
        final var rows=new ArrayList<Integer>(rowCount);
        for(int index=0;index<rowCount;index++)rows.add(index);
        setItems(FXCollections.observableArrayList(rows));
    }

    void activate(final RegistryEntry entry) {
        active=entries.indexOf(entry);
        select.accept(entry);
    }

    private void move(final KeyEvent event) {
        if(entries.isEmpty()||event.isAltDown()||event.isControlDown())return;
        final int rowPage=Math.max(1,(int)(getHeight()/getFixedCellSize())-1)*columns;
        final int candidate=switch(event.getCode()) {
            case LEFT -> active-1;
            case RIGHT -> active+1;
            case UP -> active-columns;
            case DOWN -> active<0?0:active+columns;
            case PAGE_UP -> active-rowPage;
            case PAGE_DOWN -> active+rowPage;
            case HOME -> 0;
            case END -> entries.size()-1;
            default -> Integer.MIN_VALUE;
        };
        if(candidate==Integer.MIN_VALUE)return;
        active=Math.clamp(candidate,0,entries.size()-1);
        select.accept(entries.get(active));
        scrollTo(active/columns);
        event.consume();
    }

    private final class Row extends ListCell<Integer> {
        private final HBox tiles=new HBox(4);

        @Override protected void updateItem(final Integer row,final boolean empty) {
            super.updateItem(row,empty);
            tiles.getChildren().clear();
            if(empty||row==null){setGraphic(null);return;}
            final int start=row*columns;
            for(int index=start;index<Math.min(start+columns,entries.size());index++) {
                final var entry=entries.get(index);
                final var button=createTile.apply(entry);
                button.setOnAction(event->{activate(entry);IngredientGrid.this.requestFocus();});
                tiles.getChildren().add(button);
            }
            setGraphic(tiles);
        }
    }
}
