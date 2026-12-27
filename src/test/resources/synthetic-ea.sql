-- Minimal hand-written fixture for model tables and one reference table.
-- These definitions and rows exist only to exercise the storage adapters.
CREATE TABLE t_package (
    Package_ID INTEGER PRIMARY KEY AUTOINCREMENT, Parent_ID INTEGER NOT NULL, Name TEXT NOT NULL,
    ea_guid TEXT UNIQUE, CreatedDate DATETIME, ModifiedDate DATETIME, Version TEXT, TPos INTEGER,
    PackageFlags TEXT, BatchSave INTEGER, BatchLoad INTEGER
);
CREATE TABLE t_object (
    Object_ID INTEGER PRIMARY KEY AUTOINCREMENT, Package_ID INTEGER NOT NULL, Object_Type TEXT NOT NULL, Stereotype TEXT,
    Name TEXT NOT NULL, ea_guid TEXT UNIQUE, CreatedDate DATETIME, ModifiedDate DATETIME, TPos INTEGER,
    Diagram_ID INTEGER, ParentID INTEGER, Version TEXT, Phase TEXT, Status TEXT, Scope TEXT, NType INTEGER,
    Classifier INTEGER, Abstract TEXT, Complexity TEXT, GenType TEXT, Backcolor INTEGER, Bordercolor INTEGER,
    BorderWidth INTEGER, BorderStyle INTEGER, Fontcolor INTEGER, PDATA1 TEXT, PDATA2 TEXT, Note MEMO,
    FOREIGN KEY (Package_ID) REFERENCES t_package(Package_ID)
);
CREATE TABLE t_diagram (
    Diagram_ID INTEGER PRIMARY KEY AUTOINCREMENT, ParentID INTEGER, Package_ID INTEGER NOT NULL,
    Diagram_Type TEXT NOT NULL, Name TEXT NOT NULL, ea_guid TEXT UNIQUE, CreatedDate DATETIME,
    ModifiedDate DATETIME, Version TEXT, TPos INTEGER, Orientation TEXT, Scale INTEGER, cx INTEGER, cy INTEGER,
    ShowDetails INTEGER, AttPub BOOLEAN, AttPri BOOLEAN, AttPro BOOLEAN, ShowPackageContents BOOLEAN,
    PDATA TEXT, StyleEx TEXT,
    FOREIGN KEY (Package_ID) REFERENCES t_package(Package_ID)
);
CREATE TABLE t_diagramobjects (
    Diagram_ID INTEGER NOT NULL, Object_ID INTEGER NOT NULL, Sequence INTEGER,
    RectTop INTEGER, RectLeft INTEGER, RectRight INTEGER, RectBottom INTEGER, ObjectStyle TEXT,
    FOREIGN KEY (Diagram_ID) REFERENCES t_diagram(Diagram_ID),
    FOREIGN KEY (Object_ID) REFERENCES t_object(Object_ID)
);
CREATE TABLE t_connector (
    Connector_ID INTEGER PRIMARY KEY AUTOINCREMENT, Start_Object_ID INTEGER NOT NULL, End_Object_ID INTEGER NOT NULL,
    Connector_Type TEXT NOT NULL, Direction TEXT, SubType TEXT, Stereotype TEXT, Btm_Mid_Label TEXT,
    PDATA1 TEXT, PDATA2 TEXT, PDATA3 TEXT, PDATA4 TEXT, SeqNo INTEGER,
    PtStartX INTEGER, PtStartY INTEGER, PtEndX INTEGER, PtEndY INTEGER,
    Name TEXT, Top_Mid_Label TEXT, SourceCard TEXT, DestCard TEXT, Btm_Start_Label TEXT, Btm_End_Label TEXT,
    SourceAccess TEXT, DestAccess TEXT, SourceContainment TEXT, DestContainment TEXT, SourceIsNavigable BOOLEAN,
    DestIsNavigable BOOLEAN, DestIsAggregate INTEGER, RouteStyle INTEGER, LineColor INTEGER, DiagramID INTEGER, ea_guid TEXT UNIQUE,
    FOREIGN KEY (Start_Object_ID) REFERENCES t_object(Object_ID),
    FOREIGN KEY (End_Object_ID) REFERENCES t_object(Object_ID)
);
CREATE TABLE t_diagramlinks (
    DiagramID INTEGER NOT NULL, ConnectorID INTEGER NOT NULL, Hidden BOOLEAN, Geometry TEXT, Style TEXT,
    FOREIGN KEY (DiagramID) REFERENCES t_diagram(Diagram_ID),
    FOREIGN KEY (ConnectorID) REFERENCES t_connector(Connector_ID)
);
CREATE TABLE t_attribute (
    ID INTEGER PRIMARY KEY AUTOINCREMENT, Object_ID INTEGER NOT NULL, Name TEXT NOT NULL,
    Type TEXT, Scope TEXT, LowerBound TEXT, UpperBound TEXT, Pos INTEGER, ea_guid TEXT UNIQUE,
    FOREIGN KEY (Object_ID) REFERENCES t_object(Object_ID)
);
CREATE TABLE t_operation (
    OperationID INTEGER PRIMARY KEY AUTOINCREMENT, Object_ID INTEGER NOT NULL, Name TEXT NOT NULL,
    Type TEXT, Scope TEXT, Concurrency TEXT, Pos INTEGER, ea_guid TEXT UNIQUE,
    FOREIGN KEY (Object_ID) REFERENCES t_object(Object_ID)
);
CREATE TABLE t_operationparams (
    OperationID INTEGER NOT NULL, Name TEXT NOT NULL, Type TEXT, Kind TEXT, Pos INTEGER, ea_guid TEXT UNIQUE,
    FOREIGN KEY (OperationID) REFERENCES t_operation(OperationID)
);
CREATE TABLE test_reference (Name TEXT NOT NULL);
INSERT INTO test_reference (rowid, Name) VALUES (42, 'reference data kept in output');
INSERT INTO t_package (Package_ID, Parent_ID, Name, ea_guid) VALUES (10, 0, 'Blank', '{12345678-1234-4123-8123-123456789ABC}');
