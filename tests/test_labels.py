import pathlib, sys, unittest
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / 'bridge'))
from server import board_labels

class LabelTests(unittest.TestCase):
    def test_optional_bounded_label_passthrough(self):
        a = {'id': 'fictional-a', 'name': 'QA'}
        b = {'id': 'fictional-b', 'name': 'QA'}
        self.assertEqual(board_labels({}), ([], False))
        self.assertEqual(board_labels({'labels': [], 'labelsComplete': True}), ([], True))
        self.assertEqual(board_labels({'labels': [a,b], 'labelsComplete': True}), ([a,b], True))
        self.assertEqual(board_labels({'labels': [a,b], 'labelsComplete': False}), ([a,b], False))
        self.assertEqual(board_labels({'labels': [a,a,{'id':'x','name':'\n'}], 'labelsComplete': True}), ([a], False))
