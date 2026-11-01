import openpyxl
wb = openpyxl.load_workbook(r'c:\Users\David\Desktop\test\20260708工行查询结果.xlsx', read_only=True)
ws = wb.active
print('Sheet:', ws.title)
print('Total rows:', ws.max_row, 'Total cols:', ws.max_column)
for i, row in enumerate(ws.iter_rows(max_row=5, values_only=False)):
    vals = [(c.column, c.value) for c in row if c.value is not None]
    print(f'Row {i+1}: {vals}')
wb.close()
